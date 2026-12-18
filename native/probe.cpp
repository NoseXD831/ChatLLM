#include <android/NeuralNetworks.h>
#include <jni.h>
#include <memory>
#include <string>
#include <array>

// API 29+. Explicit device compilation excludes Android's CPU fallback.
// A passing ADD only establishes that the driver can run this operation.
static bool checkDevice(const ANeuralNetworksDevice *device) {
    ANeuralNetworksModel *m=nullptr;
    if (ANeuralNetworksModel_create(&m)) return false;
    std::unique_ptr<ANeuralNetworksModel,decltype(&ANeuralNetworksModel_free)> model(m,ANeuralNetworksModel_free);
    uint32_t dims[]={1,256};
    ANeuralNetworksOperandType tensor{ANEURALNETWORKS_TENSOR_FLOAT32,2,dims,0,0};
    ANeuralNetworksOperandType scalar{ANEURALNETWORKS_INT32,0,nullptr,0,0};
    for(int i=0;i<4;i++) if(ANeuralNetworksModel_addOperand(m,i==2?&scalar:&tensor)) return false;
    int32_t activation=ANEURALNETWORKS_FUSED_NONE;
    uint32_t inputs[]={0,1,2},output=3;
    if(ANeuralNetworksModel_setOperandValue(m,2,&activation,sizeof activation) ||
       ANeuralNetworksModel_addOperation(m,ANEURALNETWORKS_ADD,3,inputs,1,&output) ||
       ANeuralNetworksModel_identifyInputsAndOutputs(m,2,inputs,1,&output) ||
       ANeuralNetworksModel_finish(m)) return false;
    ANeuralNetworksCompilation *c=nullptr;
    if(ANeuralNetworksCompilation_createForDevices(m,&device,1,&c)) return false;
    std::unique_ptr<ANeuralNetworksCompilation,decltype(&ANeuralNetworksCompilation_free)> comp(c,ANeuralNetworksCompilation_free);
    ANeuralNetworksExecution *e=nullptr;
    if(ANeuralNetworksCompilation_finish(c)||ANeuralNetworksExecution_create(c,&e)) return false;
    std::unique_ptr<ANeuralNetworksExecution,decltype(&ANeuralNetworksExecution_free)> exec(e,ANeuralNetworksExecution_free);
    std::array<float,256> x{},y{},z{};
    for(int i=0;i<256;i++){x[i]=i;y[i]=2;}
    if(ANeuralNetworksExecution_setInput(e,0,nullptr,x.data(),sizeof x) ||
       ANeuralNetworksExecution_setInput(e,1,nullptr,y.data(),sizeof y) ||
       ANeuralNetworksExecution_setOutput(e,0,nullptr,z.data(),sizeof z) ||
       ANeuralNetworksExecution_compute(e)) return false;
    for(int i=0;i<256;i++) if(z[i]!=i+2) return false;
    return true;
}

extern "C" JNIEXPORT jstring JNICALL
Java_me_rerere_ai_provider_DeviceProbe_run(JNIEnv* env,jobject) {
    uint32_t count=0;
    std::string report;
    if(ANeuralNetworks_getDeviceCount(&count)) return nullptr;
    for(uint32_t i=0;i<count;i++) {
        ANeuralNetworksDevice *dev=nullptr;
        int32_t type=0;
        const char *name=nullptr;
        if(ANeuralNetworks_getDevice(i,&dev)||ANeuralNetworksDevice_getType(dev,&type)||
           type!=ANEURALNETWORKS_DEVICE_ACCELERATOR||ANeuralNetworksDevice_getName(dev,&name)||!name) continue;
        report+=std::string(name)+(checkDevice(dev)?" · ADD ✓\n":" · ADD ✗\n");
    }
    return env->NewStringUTF(report.c_str());
}
