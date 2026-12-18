// Separate JNI symbols and memory for the opt-in Hexagon build.
#define CHAT_HTP
#define Java_me_rerere_ai_provider_DeviceEngine_configure Java_me_rerere_ai_provider_DeviceEngine_configureHtp
#define Java_me_rerere_ai_provider_DeviceEngine_generate Java_me_rerere_ai_provider_DeviceEngine_generateHtp
#define Java_me_rerere_ai_provider_DeviceEngine_releaseCpu Java_me_rerere_ai_provider_DeviceEngine_releaseHtp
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
