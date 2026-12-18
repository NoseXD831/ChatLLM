// Separate JNI symbols and memory for the opt-in Hexagon build.
#define CHAT_HTP
#define Java_me_rerere_ai_provider_DeviceEngine_configure Java_me_rerere_ai_provider_DeviceEngine_configureHtp
#define Java_me_rerere_ai_provider_DeviceEngine_generate Java_me_rerere_ai_provider_DeviceEngine_generateHtp
#define Java_me_rerere_ai_provider_DeviceEngine_releaseCpu Java_me_rerere_ai_provider_DeviceEngine_releaseHtp
#include <ggml-hexagon.h>
#include <ggml-alloc.h>
#include <ggml-backend.h>
#include <ggml.h>
#include <array>
static ggml_backend_dev_t htpDevice=nullptr;
static bool observed=false;
static bool watchMatrix(ggml_tensor *node, bool ask, void *) {
    if (!ask) { observed=true; return true; }
    if (observed || node->op!=GGML_OP_MUL_MAT || !node->buffer) return false;
    return ggml_backend_buft_get_device(ggml_backend_buffer_get_type(node->buffer))==htpDevice;
}
#include "../chat.cpp"

extern "C" JNIEXPORT jboolean JNICALL
Java_me_rerere_ai_provider_DeviceEngine_setDspDirectory(JNIEnv *env,jobject,jstring libdir) {
    const char *dir=env->GetStringUTFChars(libdir,nullptr);
    if (!dir) return JNI_FALSE;
    // Only the signed application's extracted JNI directory, never external storage.
    bool ok=setenv("ADSP_LIBRARY_PATH",dir,1)==0;
    env->ReleaseStringUTFChars(libdir,dir);
    return ok;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_me_rerere_ai_provider_DeviceEngine_observedHtp(JNIEnv*,jobject) { return observed; }

// Direct device submission: never let the scheduler substitute a CPU result.
extern "C" JNIEXPORT jint JNICALL
Java_me_rerere_ai_provider_DeviceEngine_testHtp(JNIEnv*,jobject) try {
    if (htpDevice) return 0;
    auto reg=ggml_backend_hexagon_reg();
    if (!reg) return 1;
    auto dev=ggml_backend_reg_dev_count(reg)>0 ? ggml_backend_reg_dev_get(reg,0) : nullptr;
    if (!dev) return 2;
    std::unique_ptr<ggml_backend,decltype(&ggml_backend_free)> htp(ggml_backend_dev_init(dev,nullptr),ggml_backend_free);
    if (!htp) return 3;
    std::unique_ptr<ggml_context,decltype(&ggml_free)> ctx(ggml_init({2*1024*1024,nullptr,true}),ggml_free);
    if (!ctx) return 4;
    auto a=ggml_new_tensor_2d(ctx.get(),GGML_TYPE_F16,256,128);
    auto b=ggml_new_tensor_2d(ctx.get(),GGML_TYPE_F32,256,1);
    auto c=ggml_mul_mat(ctx.get(),a,b);
    auto graph=ggml_new_graph(ctx.get());
    ggml_build_forward_expand(graph,c);
    std::unique_ptr<ggml_backend_buffer,decltype(&ggml_backend_buffer_free)> buf(
        ggml_backend_alloc_ctx_tensors(ctx.get(),htp.get()),ggml_backend_buffer_free);
    if (!buf || !ggml_backend_dev_supports_op(dev,c)) return 5;
    std::array<ggml_fp16_t,128*256> weights{};
    std::array<float,256> input{};
    std::array<float,128> output{};
    for (int i=0;i<128;i++) {
        weights[i*256+i]=ggml_fp32_to_fp16(1.f);
        input[i]=float(i+1);
    }
    ggml_backend_tensor_set(a,weights.data(),0,sizeof weights);
    ggml_backend_tensor_set(b,input.data(),0,sizeof input);
    if (ggml_backend_graph_compute(htp.get(),graph)!=GGML_STATUS_SUCCESS) return 6;
    ggml_backend_tensor_get(c,output.data(),0,sizeof output);
    for (int i=0;i<128;i++) if (output[i]!=input[i]) return 7;
    htpDevice=dev;
    return 0;
} catch (...) { return 8; }
