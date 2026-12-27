# Weight-only INT8: weights stored per-channel int8 + DequantizeLinear, compute stays float.
import sys, os, time, numpy as np, onnx, onnxruntime as ort
from onnx import numpy_helper as nh, helper as h, TensorProto as T, version_converter
d=sys.argv[1]
m=onnx.load(d+'/sface_fp32.onnx')
inits={i.name for i in m.graph.initializer}
keep=[i for i in m.graph.input if i.name not in inits]
del m.graph.input[:]; m.graph.input.extend(keep)
m=version_converter.convert_version(m,13); m.ir_version=8
new=[];nodes=[]
for t in m.graph.initializer:
    a=nh.to_array(t)
    if a.dtype==np.float32 and a.size>2000 and a.ndim>=2:
        ax=0; r=tuple(range(1,a.ndim)); s=np.abs(a).max(axis=r)/127; s[s==0]=1
        q=np.clip(np.round(a/s.reshape((-1,)+(1,)*(a.ndim-1))),-127,127).astype(np.int8)
        new+= [nh.from_array(q,t.name+'_q'),nh.from_array(s.astype(np.float32),t.name+'_s'),nh.from_array(np.zeros(len(s),np.int8),t.name+'_z')]
        nodes.append(h.make_node('DequantizeLinear',[t.name+'_q',t.name+'_s',t.name+'_z'],[t.name],axis=0,name='dq_'+t.name))
    else: new.append(t)
del m.graph.initializer[:]; m.graph.initializer.extend(new)
old=list(m.graph.node); del m.graph.node[:]; m.graph.node.extend(nodes+old)
onnx.checker.check_model(m); onnx.save(m,d+'/sface_w8.onnx')
x=np.random.default_rng(0).uniform(0,255,(1,3,112,112)).astype(np.float32); ref=None
for name,cfg in [('sface_fp32',{}),('sface_int8',{}),('sface_w8',{}),('sface_w8',{'session.disable_quant_qdq':'1'})]:
    so=ort.SessionOptions(); so.intra_op_num_threads=2; so.log_severity_level=3
    for k,v in cfg.items(): so.add_session_config_entry(k,v)
    a=time.perf_counter(); s=ort.InferenceSession(f'{d}/{name}.onnx',so,providers=['CPUExecutionProvider']); load=time.perf_counter()-a
    n=s.get_inputs()[0].name
    for _ in range(5): y=s.run(None,{n:x})[0][0]
    ts=[]
    for _ in range(30): a=time.perf_counter(); s.run(None,{n:x}); ts.append((time.perf_counter()-a)*1e3)
    if ref is None: ref=y
    print(name,cfg,'MB',round(os.path.getsize(f'{d}/{name}.onnx')/1e6,2),'load ms',round(load*1e3),'median ms',round(float(np.median(ts)),1),'cos vs fp32',round(float(y@ref/np.linalg.norm(y)/np.linalg.norm(ref)),5))
