from huggingface_hub import HfApi
import urllib.request
for r,f in (('litert-community/gemma-4-E2B-it-litert-lm','gemma-4-E2B-it.litertlm'),('litert-community/Qwen3-0.6B-int4','qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm')):
    i=HfApi().model_info(r,files_metadata=True)
    s=[x for x in i.siblings if x.rfilename==f][0]
    q=urllib.request.Request(f'https://huggingface.co/{r}/resolve/{i.sha}/{f}',method='HEAD')
    print(r,'COMMIT',i.sha,'SIZE',s.size,'SHA256',s.lfs.sha256 if s.lfs else None,'PINNED LENGTH',urllib.request.urlopen(q).headers.get('Content-Length'))
