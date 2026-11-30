import json, collections
p=r'analysis-20261128\apktool-out\assets\flutter_assets\AssetManifest.json'
d=json.load(open(p,encoding='utf-8'))
print('assets', len(d))
c=collections.Counter()
for k in d:
    parts=k.split('/')
    c['/'.join(parts[:3]) if len(parts)>2 else '/'.join(parts[:2])]+=1
for k,v in c.most_common(60): print(v,k)
