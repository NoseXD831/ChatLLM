#include <jni.h>
#include <llama.h>
#include <memory>
#include <string>
#include <vector>
#include <mutex>
#include <algorithm>

#if !defined(CHAT_VISION) && !defined(CHAT_VK)
#define CHAT_CPU
#include <ggml-cpu.h>
// All accesses are serialized by DeviceProvider.lock.
struct Resident {
    std::string path;
    std::unique_ptr<llama_model,decltype(&llama_model_free)> model{nullptr,llama_model_free};
    std::unique_ptr<ggml_threadpool,decltype(&ggml_threadpool_free)> pool{nullptr,ggml_threadpool_free};
    std::unique_ptr<llama_context,decltype(&llama_free)> ctx{nullptr,llama_free};
    std::vector<llama_token> prefix;
    void clear() {
        ctx.reset();
        pool.reset();
        model.reset();
        path.clear();
        prefix.clear();
    }
};
static Resident cache;
static int workers = 3;
static bool compact = false;
static int thinkingLimit = 0;
extern "C" JNIEXPORT void JNICALL
Java_me_rerere_ai_provider_DeviceEngine_configure(JNIEnv*, jobject, jint threads, jboolean flash, jint budget) {
    thinkingLimit = budget;
    if (compact != bool(flash) || workers != threads) {
        workers = std::clamp<int>(threads,1,6);
        cache.ctx.reset();
        cache.prefix.clear();
        compact = flash;
    }
    if (cache.ctx) llama_set_n_threads(cache.ctx.get(),workers,workers);
}
extern "C" JNIEXPORT void JNICALL
Java_me_rerere_ai_provider_DeviceEngine_releaseCpu(JNIEnv*, jobject) { cache.clear(); }
#endif

#if defined(CHAT_VISION)
#include <mtmd.h>
#include <mtmd-helper.h>
// DeviceProvider.lock serializes generation, warm-up and release.
static std::string visualPath;
static std::unique_ptr<llama_model,decltype(&llama_model_free)> visualModel(nullptr,llama_model_free);
extern "C" JNIEXPORT void JNICALL
Java_me_rerere_ai_provider_DeviceEngine_releaseVisual(JNIEnv*, jobject) {
    visualModel.reset();
    visualPath.clear();
}
extern "C" JNIEXPORT jint JNICALL
Java_me_rerere_ai_provider_DeviceEngine_generateVisual(JNIEnv *env, jobject self, jstring file,
        jbyteArray input, jint limit, jfloat temperature, jstring projector, jobjectArray images) try {
#elif defined(CHAT_VK)
#include <ggml-vulkan.h>
extern "C" JNIEXPORT jint JNICALL
Java_me_rerere_ai_provider_DeviceEngine_generateVk(JNIEnv *env, jobject self, jstring file,
        jbyteArray input, jint limit, jfloat temperature, jint layers) try {
    if (ggml_backend_vk_get_device_count() < 1) return -4;
#else
extern "C" JNIEXPORT jint JNICALL
Java_me_rerere_ai_provider_DeviceEngine_generate(JNIEnv *env, jobject self, jstring file,
        jbyteArray input, jint limit, jfloat temperature) try {
#endif
    static std::once_flag init;
    std::call_once(init, llama_backend_init);
#ifdef CHAT_VISION
    auto silent = [](ggml_log_level, const char*, void*) {};
    mtmd_helper_log_set(silent,nullptr);
    llama_log_set(silent,nullptr);
#endif
    auto send = env->GetMethodID(env->GetObjectClass(self), "emitBytes", "([B)Z");
    if (!send) return -1;
    auto token = env->GetMethodID(env->GetObjectClass(self), "onToken", "()V");
    if (!token) return -1;
    auto emit = [&](const std::string &part) {
        auto bytes = env->NewByteArray(part.size());
        if (!bytes) return false;
        if (!part.empty()) env->SetByteArrayRegion(bytes,0,part.size(),(const jbyte*)part.data());
        auto ok = env->CallBooleanMethod(self,send,bytes);
        env->DeleteLocalRef(bytes);
        return !env->ExceptionCheck() && ok;
    };
    auto mp = llama_model_default_params();
#ifdef CHAT_VK
    mp.n_gpu_layers = layers;
#elif defined(CHAT_HTP)
    ggml_backend_dev_t devices[] = {htpDevice, nullptr};
    if (!devices[0]) return -4;
    mp.devices=devices;
    mp.n_gpu_layers=99;
#else
    mp.n_gpu_layers = 0;
#endif
    const char *path = env->GetStringUTFChars(file,nullptr);
    if (!path) return -1;
#ifdef CHAT_CPU
    if (cache.path != path) {
        cache.clear();
        cache.path=path;
    }
    auto &model=cache.model;
    if (!model) model.reset(llama_model_load_from_file(path,mp));
#elif defined(CHAT_VISION)
    if (visualPath!=path) {
        visualModel.reset();
        visualPath=path;
    }
    auto &model=visualModel;
    if (!model) model.reset(llama_model_load_from_file(path,mp));
#else
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model(
        llama_model_load_from_file(path,mp),llama_model_free);
#endif
    env->ReleaseStringUTFChars(file,path);
    if (!model) return -1;
    const auto *vocab = llama_model_get_vocab(model.get());
    std::string prompt(env->GetArrayLength(input),' ');
    env->GetByteArrayRegion(input,0,prompt.size(),(jbyte*)prompt.data());
#ifdef CHAT_VISION
    if (limit==0) return 0;
    int n=0;
    llama_pos past=0;
#else
    std::vector<llama_token> tokens(4096);
    int n = llama_tokenize(vocab,prompt.data(),prompt.size(),tokens.data(),tokens.size(),true,true);
    if (n < 0 || n >= 4064) return -2;
#endif
    auto cp = llama_context_default_params();
    cp.n_ctx=4096; cp.n_batch=128; cp.n_threads=3; cp.n_threads_batch=3;
#ifdef CHAT_CPU
    cp.n_threads=workers;
    cp.n_threads_batch=workers;
#ifdef CHAT_HTP
    cp.flash_attn_type=LLAMA_FLASH_ATTN_TYPE_DISABLED;
    observed=false;
    cp.cb_eval=watchMatrix;
#else
    cp.flash_attn=compact;
#endif
    if (compact) cp.type_k=cp.type_v=GGML_TYPE_Q8_0;
    auto &ctx=cache.ctx;
    if (!ctx) {
        auto params=ggml_threadpool_params_default(workers);
        params.poll=0;
        cache.pool.reset(ggml_threadpool_new(&params));
        if (!cache.pool) return -1;
        ctx.reset(llama_init_from_model(model.get(),cp));
        if (ctx) llama_attach_threadpool(ctx.get(),cache.pool.get(),nullptr);
    }
#else
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(
        llama_init_from_model(model.get(),cp),llama_free);
#endif
    if (!ctx) return -1;
#ifdef CHAT_VISION
    if (env->GetArrayLength(images)==0) {
        std::vector<llama_token> ids(4096);
        n=llama_tokenize(vocab,prompt.data(),prompt.size(),ids.data(),ids.size(),true,true);
        if (n<=0 || n>=4064) return -2;
        while (past<n) {
            if (!emit("")) return -3;
            int size=std::min<int>(128,n-past);
            if (llama_decode(ctx.get(),llama_batch_get_one(ids.data()+past,size))) return -1;
            past+=size;
        }
    } else {
        auto params = mtmd_context_params_default();
        params.use_gpu=false; params.n_threads=3; params.warmup=false;
        params.image_max_tokens=512;
        const char * proj = env->GetStringUTFChars(projector,nullptr);
        if (!proj) return -1;
        std::unique_ptr<mtmd_context,decltype(&mtmd_free)> vision(
            mtmd_init_from_file(proj,model.get(),params),mtmd_free);
        env->ReleaseStringUTFChars(projector,proj);
        if (!vision || !emit("")) return -1;
        std::vector<std::unique_ptr<mtmd_bitmap,decltype(&mtmd_bitmap_free)>> owned;
        std::vector<const mtmd_bitmap*> refs;
        for (int i=0;i<env->GetArrayLength(images);++i) {
            auto raw=(jbyteArray)env->GetObjectArrayElement(images,i);
            std::vector<unsigned char> data(env->GetArrayLength(raw));
            env->GetByteArrayRegion(raw,0,data.size(),(jbyte*)data.data());
            env->DeleteLocalRef(raw);
            auto bitmap=mtmd_helper_bitmap_init_from_buf(vision.get(),data.data(),data.size());
            if (!bitmap) return -5;
            owned.emplace_back(bitmap,mtmd_bitmap_free);
            refs.push_back(bitmap);
        }
        std::unique_ptr<mtmd_input_chunks,decltype(&mtmd_input_chunks_free)> chunks(
            mtmd_input_chunks_init(),mtmd_input_chunks_free);
        mtmd_input_text text{prompt.c_str(),true,true};
        if (mtmd_tokenize(vision.get(),chunks.get(),&text,refs.data(),refs.size())) return -5;
        n=mtmd_helper_get_n_tokens(chunks.get());
        if (n>=4064) return -2;
        if (!emit("") || mtmd_helper_eval_chunks(vision.get(),ctx.get(),chunks.get(),0,0,128,true,&past)) return -5;
    }
#else
    int reuse=0;
#ifdef CHAT_CPU
    // Always evaluate the final token for fresh logits, even on regeneration.
    while (reuse<n-1 && reuse<(int)cache.prefix.size() && cache.prefix[reuse]==tokens[reuse]) ++reuse;
    auto mem=llama_get_memory(ctx.get());
    if (!reuse || !llama_memory_seq_rm(mem,0,reuse,-1)) {
        llama_memory_clear(mem,true);
        reuse=0;
    }
    cache.prefix.clear();
#endif
    for (int i=reuse;i<n;i+=128) {
        if (!emit("")) return -3;
        if (llama_decode(ctx.get(),llama_batch_get_one(tokens.data()+i,std::min(128,n-i)))) return -1;
    }
#endif
#ifdef CHAT_CPU
    cache.prefix.assign(tokens.begin(),tokens.begin()+n);
#endif
    std::unique_ptr<llama_sampler,decltype(&llama_sampler_free)> sampler(
        llama_sampler_chain_init(llama_sampler_chain_default_params()),llama_sampler_free);
#ifdef CHAT_VISION
    llama_sampler_chain_add(sampler.get(),llama_sampler_init_penalties(128,1.10f,0.05f,0.0f));
#endif
    if (temperature>0) {
        llama_sampler_chain_add(sampler.get(),llama_sampler_init_top_k(20));
        llama_sampler_chain_add(sampler.get(),llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler.get(),llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    } else llama_sampler_chain_add(sampler.get(),llama_sampler_init_greedy());
    std::string pending;
    const int available=std::min<int>(4096-n,limit);
#ifdef CHAT_CPU
    // Reserve final answer space. Feed the delimiter through decode so that the
    // model sees the same sequence as the UI and the next prompt cache.
    const int cutoff=std::min<int>(thinkingLimit,available/2);
    std::vector<llama_token> close(16);
    std::string suffix;
    bool reasoning=cutoff>0;
    if (reasoning) {
        const std::string delimiter="\n</think>\n\n";
        int count=llama_tokenize(vocab,delimiter.data(),delimiter.size(),close.data(),close.size(),false,true);
        if (count<=0 || count>=(available-cutoff)) return -2;
        close.resize(count);
    }
    size_t forced=0;
#endif
    for (int i=0;i<available;++i) {
        llama_token t;
#ifdef CHAT_CPU
        if (reasoning && i>=cutoff && forced<close.size()) {
            t=close[forced++];
            llama_sampler_accept(sampler.get(),t);
        } else
#endif
        t=llama_sampler_sample(sampler.get(),ctx.get(),-1);
        if (llama_vocab_is_eog(vocab,t)) return 0;
        env->CallVoidMethod(self,token);
        if (env->ExceptionCheck()) return -3;
        char piece[2048];
        int len=llama_token_to_piece(vocab,t,piece,sizeof(piece),0,true);
        if (len<0) return -1;
#ifdef CHAT_CPU
        if (reasoning) {
            suffix.append(piece,len);
            if (suffix.find("</think>")!=std::string::npos) reasoning=false;
            if (suffix.size()>10) suffix.erase(0,suffix.size()-10);
        }
#endif
        pending.append(piece,len);
        // Byte fallback tokens can split a UTF-8 character across calls.
        size_t k=pending.size();
        while (k && ((pending[k-1]&0xc0)==0x80)) --k;
        unsigned char lead=k ? pending[k-1] : 0;
        size_t extra=lead>=240 ? 3 : lead>=224 ? 2 : lead>=192 ? 1 : 0;
        if (pending.size()-k>=extra) {
            if (!emit(pending)) return -3;
            pending.clear();
        }
        auto batch=llama_batch_get_one(&t,1);
#ifdef CHAT_VISION
        batch.pos=&past;
#endif
        if (llama_decode(ctx.get(),batch)) {
#ifdef CHAT_CPU
            cache.clear();
#endif
            return -1;
        }
#ifdef CHAT_CPU
        cache.prefix.push_back(t);
#endif
#ifdef CHAT_VISION
        ++past;
#endif
    }
    return 1;
} catch (...) { return -1; }
