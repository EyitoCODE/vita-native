# Opt-in QA compiler memory in the timing report

The existing cold-build QA memory sampler already emits aggregate compiler process-tree RSS, meaning resident memory in the sampled compiler processes. The primary compiler's timing report now includes the largest sum seen in a complete sample, complete/total samples, and the time spent probing. It shows unavailable when there is no usable peak. No per-object, process, device or path fields are added to the shareable report.

This is sampled compile-worker RSS, not whole-app memory, linker memory, or a guaranteed true peak. Incomplete samples are not used as zeroes. The sampler remains off in ordinary builds and the existing isolated QA opt-in is unchanged.

Host tests cover incomplete and absent samples, numeric validation, refusal of malformed events, and replacement by a fresh compiler report. No real memory measurement or Android build was taken for this change.
