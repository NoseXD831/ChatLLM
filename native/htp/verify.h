#pragma once
#include <array>
#include <cmath>
#include <cstdio>
#include <string>

using Outputs = std::array<float,128>;

// Account for half precision conversion (one unit at 1.0), and two
// quantization scales in Q8. All expected values are nonzero.
inline bool verifyOutputs(const Outputs &expected,const Outputs &actual,bool q8,std::string &details) {
    const float tolerance=q8 ? 0.005f : 1.f/1024;
    int worst=0, failures=0;
    float maxError=0;
    for (int i=0;i<128;++i) {
        const float error=std::fabs(expected[i]-actual[i]);
        if (!std::isfinite(error) || error>std::fabs(expected[i])*tolerance) ++failures;
        if (!std::isfinite(error) || error>maxError) { worst=i; maxError=error; }
    }
    char msg[200];
    std::snprintf(msg,sizeof msg,"%s %d/128 | #%d: %.7g -> %.7g | max |err| %.7g",
        q8?"Q8_0":"FP16",128-failures,worst,expected[worst],actual[worst],maxError);
    if (!details.empty()) details+="\n";
    details+=msg;
    return failures==0;
}
