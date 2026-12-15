#!/usr/bin/env python3
"""Moves the dictation model's numbers into a file of their own.

Android can then read them in as they're needed. Otherwise loading takes over 300 MB for a moment, which is
more than a small device has. Usage: prepare-dictation.py folder
"""
import os, sys
import onnxruntime as ort

model = os.path.join(sys.argv[1], "encoder.onnx")
options = ort.SessionOptions()
options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_EXTENDED
options.optimized_model_filepath = model + ".new"
options.add_session_config_entry("session.optimized_model_external_initializers_file_name", "encoder.data")
options.add_session_config_entry("session.optimized_model_external_initializers_min_size_in_bytes", "1024")
ort.InferenceSession(model, options, providers=["CPUExecutionProvider"])
os.replace(model + ".new", model)
