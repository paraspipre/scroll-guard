import json,io,time,numpy as np,torch,timm,onnx,onnxruntime as ort,urllib.request
from PIL import Image
m=timm.create_model('hf_hub:Marqo/nsfw-image-detection-384',pretrained=True).eval()
c=timm.data.resolve_model_data_config(m); print('cfg',c); print('labels',m.pretrained_cfg.get('label_names'),m.pretrained_cfg.get('architecture'))
class W(torch.nn.Module):
    def __init__(s): super().__init__(); s.m=m
    def forward(s,x): return s.m(x).softmax(-1)
x=torch.zeros(1,3,384,384)
torch.onnx.export(W(),x,'f.onnx',opset_version=17,input_names=['x'],output_names=['p'],dynamo=False)
from onnxruntime.quantization import quantize_dynamic,QuantType
quantize_dynamic('f.onnx','q.onnx',weight_type=QuantType.QUInt8,op_types_to_quantize=['MatMul'])
import os; print('sizes',os.path.getsize('f.onnx'),os.path.getsize('q.onnx'))
o=ort.SessionOptions(); o.intra_op_num_threads=2
F=ort.InferenceSession('f.onnx',o); Q=ort.InferenceSession('q.onnx',o)
mean=np.array(c['mean'],np.float32).reshape(3,1,1); std=np.array(c['std'],np.float32).reshape(3,1,1)
def prep(im): return ((np.asarray(im.convert('RGB').resize((384,384),Image.BILINEAR),np.float32).transpose(2,0,1)/255-mean)/std)[None]
labels=m.pretrained_cfg.get('label_names') or ['NSFW','SFW']; n=[i for i,l in enumerate(labels) if 'NSFW' in l.upper()][0]
from datasets import load_dataset
def run(name,it,k):
    f=[];q=[];t=0;caps=[]
    for r in it:
        im=r.get('image') or r.get('img')
        if im is None: continue
        p=prep(im); f.append(F.run(None,{'x':p})[0][0][n]); s=time.time(); q.append(Q.run(None,{'x':p})[0][0][n]); t+=time.time()-s
        if len(q)>=k: break
    f=np.array(f);q=np.array(q); print(name,len(q),'max diff',round(float(abs(f-q).max()),3),{th:int((q>th).sum()) for th in (.3,.5,.7,.8,.9,.95)},'float',{th:int((f>th).sum()) for th in (.5,.8,.9)},'ms',round(1000*t/len(q)),flush=True)
for name,args,kw in [('coco photos',('detection-datasets/coco',),{'split':'val'}),('flickr people',('nlphuji/flickr30k',),{'split':'test'}),('food',('ethz/food101',),{'split':'validation'}),('fashion',('ashraq/fashion-product-images-small',),{'split':'train'}),('screens',('rootsautomation/RICO-Screen2Words',),{'split':'test'}),('faces',('nielsr/CelebA-faces',),{'split':'train'})]:
    try: run(name,load_dataset(*args,streaming=True,**kw),300)
    except Exception as e: print(name,'FAILED',str(e)[:150],flush=True)
