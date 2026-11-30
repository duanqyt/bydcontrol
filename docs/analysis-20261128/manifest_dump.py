import sys, json
from androguard.core.apk import APK

p = r'analysis-20261125\com.byd.aeri.caranywhere.apk'
a = APK(p)
print('package:', a.get_package())
print('versionName:', a.get_androidversion_name())
print('versionCode:', a.get_androidversion_code())
print('minSdk:', a.get_min_sdk_version(), 'targetSdk:', a.get_target_sdk_version())
print('appName:', a.get_app_name())
print('main activity:', a.get_main_activity())
print('permissions:', len(a.get_permissions()))
for x in a.get_permissions():
    print('  P', x)
for tag in ['uses-feature', 'uses-library', 'meta-data']:
    print(tag)
print('activities:', len(a.get_activities()))
print('services:', len(a.get_services()))
print('receivers:', len(a.get_receivers()))
print('providers:', len(a.get_providers()))
print('\n--- ACTIVITIES ---')
for x in a.get_activities():
    print(' ', x)
print('\n--- SERVICES ---')
for x in a.get_services():
    print(' ', x)
print('\n--- RECEIVERS ---')
for x in a.get_receivers():
    print(' ', x)
print('\n--- PROVIDERS ---')
for x in a.get_providers():
    print(' ', x)
print('\n--- APPLICATION ATTRS ---')
app = a.get_android_manifest_xml().find('application')
for k, v in app.attrib.items():
    print(' ', k, '=', v)
print('\n--- INTENT FILTERS (exported candidates) ---')
xml = a.get_android_manifest_xml()
for comp in xml.iter():
    if comp.tag.endswith(('activity', 'activity-alias', 'service', 'receiver', 'provider')):
        name = comp.get('{http://schemas.android.com/apk/res/android}name')
        exp = comp.get('{http://schemas.android.com/apk/res/android}exported')
        filters = comp.findall('intent-filter')
        acts = []
        cats = []
        datas = []
        for f in filters:
            for c in f:
                if c.tag.endswith('action'):
                    acts.append(c.get('{http://schemas.android.com/apk/res/android}name'))
                elif c.tag.endswith('category'):
                    cats.append(c.get('{http://schemas.android.com/apk/res/android}name'))
                elif c.tag.endswith('data'):
                    datas.append(dict(c.attrib))
        if filters:
            print(f'{comp.tag.split("}")[-1]} {name} exported={exp}')
            for x in acts: print('    A', x)
            for x in cats: print('    C', x)
            for x in datas: print('    D', x)
