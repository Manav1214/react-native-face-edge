import sys, importlib.util, torch, numpy as np, onnxruntime as ort, os
d=sys.argv[1]; sp=importlib.util.spec_from_file_location('mf',d+'/fas/MiniFASNet.py'); mf=importlib.util.module_from_spec(sp); sp.loader.exec_module(mf)
import pickle, types, collections
OK={('collections','OrderedDict'),('torch._utils','_rebuild_tensor_v2'),('torch._utils','_rebuild_tensor'),('torch','FloatStorage'),('torch','LongStorage')}
class U(pickle.Unpickler):
    def find_class(s,m,n):
        if (m,n) not in OK: raise pickle.UnpicklingError(f'blocked {m}.{n}')
        return super().find_class(m,n)
P=types.ModuleType('safe_pickle'); P.Unpickler=U; P.load=lambda f,**k:U(f,**k).load(); P.UnpicklingError=pickle.UnpicklingError
class W(torch.nn.Module):
    def __init__(s,n): super().__init__(); s.n=n
    def forward(s,x): return torch.softmax(s.n(x),1)
for f,c in [('fas_v2',mf.MiniFASNetV2),('fas_v1se',mf.MiniFASNetV1SE)]:
    sd=torch.load(f'{d}/models/{f}.pth',map_location='cpu',weights_only=False,pickle_module=P)
    sd={k.removeprefix('module.'):v for k,v in sd.items()}
    n=c(conv6_kernel=(5,5)); n.load_state_dict(sd); w=W(n).eval()
    x=torch.rand(1,3,80,80)*255; o=f'{d}/models/{f}.onnx'
    torch.onnx.export(w,x,o,input_names=['input'],output_names=['prob'],opset_version=13,dynamo=False)
    y=ort.InferenceSession(o,providers=['CPUExecutionProvider']).run(None,{'input':x.numpy()})[0]
    print(f,os.path.getsize(o),'max diff',float(np.abs(y-w(x).detach().numpy()).max()))
