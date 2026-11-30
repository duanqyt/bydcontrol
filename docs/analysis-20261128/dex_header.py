import struct
p=r'analysis-20261128\apktool-out\classes.dex'
with open(p,'rb') as f:
    data=f.read(112)
print(data[:8])
magic=data[:8]
if magic.startswith(b'dex\n'):
    ver=magic[4:7]
    checksum,=struct.unpack('<I',data[8:12])
    file_size,header_size,endian_tag=struct.unpack('<III',data[32:44])
    string_ids,string_ids_off=struct.unpack('<II',data[56:64])
    type_ids,=struct.unpack('<I',data[64:68])
    proto_ids,=struct.unpack('<I',data[72:76])
    field_ids,=struct.unpack('<I',data[80:84])
    method_ids,=struct.unpack('<I',data[88:92])
    class_defs,=struct.unpack('<I',data[96:100])
    print('version',ver,'file_size',file_size,'header',header_size)
    print('strings',string_ids,'types',type_ids,'protos',proto_ids,'fields',field_ids,'methods',method_ids,'classes',class_defs)
