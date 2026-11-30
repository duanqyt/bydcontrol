import zipfile, collections, json, sys

p = r'analysis-20261125\com.byd.aeri.caranywhere.apk'
z = zipfile.ZipFile(p)
infos = z.infolist()
print('entries', len(infos))
dex = [i for i in infos if i.filename.endswith('.dex')]
print('dex', len(dex), 'total MB', round(sum(i.file_size for i in dex) / 1048576, 1))
for i in dex:
    print(' ', i.filename, round(i.file_size / 1048576, 2), 'MB')

libs = collections.Counter()
libsizes = collections.Counter()
for i in infos:
    if i.filename.startswith('lib/'):
        parts = i.filename.split('/')
        if len(parts) >= 3:
            libs[parts[1] + '/' + parts[2]] += 1
            libsizes[parts[1] + '/' + parts[2]] += i.file_size
print('\nlibs', sum(libs.values()), 'files')
for k, v in libs.most_common(40):
    print(' ', k, v, round(libsizes[k] / 1048576, 1), 'MB')

ext = collections.Counter()
sizes = collections.Counter()
for i in infos:
    n = i.filename
    e = n.rsplit('.', 1)[-1].lower() if '.' in n.rsplit('/', 1)[-1] else '(none)'
    ext[e] += 1
    sizes[e] += i.file_size
print('\nextensions:')
for k, v in ext.most_common(20):
    print(' ', k, v, round(sizes[k] / 1048576, 1), 'MB')

print('\nassets top-level:')
a = collections.Counter()
asz = collections.Counter()
for i in infos:
    if i.filename.startswith('assets/'):
        parts = i.filename.split('/')
        key = parts[1] if len(parts) > 1 else '(root)'
        a[key] += 1
        asz[key] += i.file_size
for k, v in a.most_common(40):
    print(' ', k, v, round(asz[k] / 1048576, 1), 'MB')

print('\nSignature files:')
for i in infos:
    if i.filename.startswith('META-INF/') and i.filename.endswith(('.RSA', '.DSA', '.EC', '.SF', '.MF')):
        print(' ', i.filename, i.file_size)
