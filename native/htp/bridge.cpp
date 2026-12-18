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

#include "verify.h"
#include <limits>
static std::string details;

extern "C" JNIEXPORT jstring JNICALL
Java_me_rerere_ai_provider_DeviceEngine_htpReport(JNIEnv *env,jobject) {
    return env->NewStringUTF(details.c_str());
}

#include "product.h"

// Direct device submission: never let the scheduler substitute a CPU result.
extern "C" JNIEXPORT jint JNICALL
Java_me_rerere_ai_provider_DeviceEngine_testHtp(JNIEnv*,jobject) try {
    details.clear();
    auto reg=ggml_backend_hexagon_reg();
    if (!reg) return 1;
    auto dev=ggml_backend_reg_dev_count(reg)>0 ? ggml_backend_reg_dev_get(reg,0) : nullptr;
    if (!dev) return 2;
    std::unique_ptr<ggml_backend,decltype(&ggml_backend_free)> htp(ggml_backend_dev_init(dev,nullptr),ggml_backend_free);
    if (!htp) return 3;
    const int fp=checkProduct(reg,dev,htp.get(),false,details);
    if (fp && fp!=7) return fp;
    const int quant=checkProduct(reg,dev,htp.get(),true,details);
    if (quant || fp) return quant ? quant : fp;
    htpDevice=dev;
    return 0;
} catch (...) { return 8; }
