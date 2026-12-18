#pragma once
#include "verify.h"
#include <limits>
#include <vector>
#include <memory>
#include <ggml.h>
#include <ggml-backend.h>
#include <ggml-alloc.h>
// Keep weights, input and output in separate DSP allocations. Output cache
// invalidation must not touch input bytes in a shared RPC allocation.
static int checkProduct(ggml_backend_reg_t reg,ggml_backend_dev_t dev,ggml_backend_t backend,bool q8,std::string &details) {
    std::unique_ptr<ggml_context,decltype(&ggml_free)> ctx(ggml_init({2*1024*1024,nullptr,true}),ggml_free);
    if (!ctx) return 4;
    auto a=ggml_new_tensor_2d(ctx.get(),q8?GGML_TYPE_Q8_0:GGML_TYPE_F16,256,128);
    auto b=ggml_new_tensor_2d(ctx.get(),GGML_TYPE_F32,256,1);
    auto c=ggml_mul_mat(ctx.get(),a,b);
    auto graph=ggml_new_graph(ctx.get());
    ggml_build_forward_expand(graph,c);
    auto normal=ggml_backend_dev_buffer_type(dev);
    auto weightType=normal;
    if (q8) {
        auto extra=reinterpret_cast<ggml_backend_dev_get_extra_bufts_t>(
            ggml_backend_reg_get_proc_address(reg,"ggml_backend_dev_get_extra_bufts"));
        auto types=extra?extra(dev):nullptr;
        if (types && types[0]) weightType=types[0];
    }
    using Buffer=std::unique_ptr<ggml_backend_buffer,decltype(&ggml_backend_buffer_free)>;
    auto alloc=[](ggml_backend_buffer_type_t type,ggml_tensor *t) {
        Buffer buf(ggml_backend_buft_alloc_buffer(type,ggml_backend_buft_get_alloc_size(type,t)),ggml_backend_buffer_free);
        if (buf && ggml_backend_tensor_alloc(buf.get(),t,ggml_backend_buffer_get_base(buf.get()))!=GGML_STATUS_SUCCESS)
            buf.reset();
        return buf;
    };
    auto wa=alloc(weightType,a), ib=alloc(normal,b), oc=alloc(normal,c);
    if (!wa || !ib || !oc || !ggml_backend_dev_supports_op(dev,c)) return 5;
    std::array<float,256> input{};
    Outputs expected{},output{};
    output.fill(std::numeric_limits<float>::quiet_NaN());
    if (q8) {
        // Each block uses only +/-1 so the quantizer never rounds a
        // low-amplitude activation to zero. Every row has a distinct sum.
        std::vector<float> w(128*256);
        for (int j=0;j<256;j++) input[j]=j%2 ? -1.f : 1.f;
        for (int i=0;i<128;i++) {
            for(int j=0;j<256;j++) w[i*256+j]=input[j]*(j<i?-1.f:1.f);
            expected[i]=float(256-2*i);
        }
        std::vector<unsigned char> packed(ggml_nbytes(a));
        if (ggml_quantize_chunk(GGML_TYPE_Q8_0,w.data(),packed.data(),0,128,256,nullptr)!=packed.size()) return 5;
        ggml_backend_tensor_set(a,packed.data(),0,packed.size());
    } else {
        std::vector<ggml_fp16_t> weights(128*256);
        for (int i=0;i<128;i++) {
            weights[i*256+i]=ggml_fp32_to_fp16(1.f);
            expected[i]=input[i]=float(i+1);
        }
        ggml_backend_tensor_set(a,weights.data(),0,ggml_nbytes(a));
    }
    ggml_backend_tensor_set(b,input.data(),0,sizeof input);
    ggml_backend_tensor_set(c,output.data(),0,sizeof output);
    if (ggml_backend_graph_compute(backend,graph)!=GGML_STATUS_SUCCESS) return 6;
    ggml_backend_tensor_get(c,output.data(),0,sizeof output);
    return verifyOutputs(expected,output,q8,details)?0:7;
}
