// Host-only reference check. Build with section GC and llama.cpp b8100 GGML CPU.
#include "product.h"
#include <ggml-cpu.h>
#include <cassert>
int main() {
    std::string details;
    auto reg=ggml_backend_cpu_reg();
    auto dev=ggml_backend_reg_dev_get(reg,0);
    auto cpu=ggml_backend_dev_init(dev,nullptr);
    if (!cpu) return 1;
    const int fp=checkProduct(reg,dev,cpu,false,details);
    const int quant=checkProduct(reg,dev,cpu,true,details);
    std::puts(details.c_str());
    ggml_backend_free(cpu);
    if (fp || quant) return 2;
    Outputs expected{}, actual{};
    expected.fill(1.f);
    actual.fill(1.f);
    std::string report;
    actual[4]=0;
    assert(!verifyOutputs(expected,actual,false,report));
    actual[4]=std::numeric_limits<float>::quiet_NaN();
    assert(!verifyOutputs(expected,actual,true,report));
    actual[4]=std::numeric_limits<float>::infinity();
    assert(!verifyOutputs(expected,actual,true,report));
    actual[4]=1.02f;
    assert(!verifyOutputs(expected,actual,true,report));
    actual[4]=1.0001f;
    assert(verifyOutputs(expected,actual,false,report));
    std::puts("Validation checks passed");
}
