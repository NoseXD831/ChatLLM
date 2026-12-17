#include <jni.h>
#include <llama.h>
#include <memory>
#include <string>
#include <vector>
#include <mutex>
#include <algorithm>

extern "C" JNIEXPORT jint JNICALL
Java_me_rerere_ai_provider_DeviceEngine_generate(JNIEnv *env, jobject self, jstring file,
        jbyteArray input, jint limit, jfloat temperature) try {
    static std::once_flag init;
    std::call_once(init, llama_backend_init);
    auto send = env->GetMethodID(env->GetObjectClass(self), "emitBytes", "([B)Z");
    if (!send) return -1;
    auto emit = [&](const std::string &part) {
        auto bytes = env->NewByteArray(part.size());
        if (!bytes) return false;
        if (!part.empty()) env->SetByteArrayRegion(bytes,0,part.size(),(const jbyte*)part.data());
        auto ok = env->CallBooleanMethod(self,send,bytes);
        env->DeleteLocalRef(bytes);
        return !env->ExceptionCheck() && ok;
    };
    auto mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    const char *path = env->GetStringUTFChars(file,nullptr);
    if (!path) return -1;
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model(
        llama_model_load_from_file(path,mp),llama_model_free);
    env->ReleaseStringUTFChars(file,path);
    if (!model) return -1;
    const auto *vocab = llama_model_get_vocab(model.get());
    std::string prompt(env->GetArrayLength(input),' ');
    env->GetByteArrayRegion(input,0,prompt.size(),(jbyte*)prompt.data());
    std::vector<llama_token> tokens(4096);
    int n = llama_tokenize(vocab,prompt.data(),prompt.size(),tokens.data(),tokens.size(),true,true);
    if (n < 0 || n >= 4064) return -2;
    auto cp = llama_context_default_params();
    cp.n_ctx=4096; cp.n_batch=128; cp.n_threads=3; cp.n_threads_batch=3;
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(
        llama_init_from_model(model.get(),cp),llama_free);
    if (!ctx) return -1;
    for (int i=0;i<n;i+=128) {
        if (!emit("")) return -3;
        if (llama_decode(ctx.get(),llama_batch_get_one(tokens.data()+i,std::min(128,n-i)))) return -1;
    }
    std::unique_ptr<llama_sampler,decltype(&llama_sampler_free)> sampler(
        llama_sampler_chain_init(llama_sampler_chain_default_params()),llama_sampler_free);
    if (temperature>0) {
        llama_sampler_chain_add(sampler.get(),llama_sampler_init_top_k(20));
        llama_sampler_chain_add(sampler.get(),llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler.get(),llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    } else llama_sampler_chain_add(sampler.get(),llama_sampler_init_greedy());
    std::string pending;
    for (int i=0;i<std::min<int>(4096-n,limit);++i) {
        auto t=llama_sampler_sample(sampler.get(),ctx.get(),-1);
        if (llama_vocab_is_eog(vocab,t)) return 0;
        char piece[2048];
        int len=llama_token_to_piece(vocab,t,piece,sizeof(piece),0,false);
        if (len<0) return -1;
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
        if (llama_decode(ctx.get(),llama_batch_get_one(&t,1))) return -1;
    }
    return 1;
} catch (...) { return -1; }
