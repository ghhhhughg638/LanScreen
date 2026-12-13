import os,pathlib,subprocess as sp,zipfile,shutil,re,hashlib
P=pathlib.Path
sdk=P(os.environ['ANDROID_HOME'])
bt=sdk/'build-tools/36.0.0'
jdk=P(os.environ['JAVA_HOME'])/'bin'
jar=sdk/'platforms/android-37.0/android.jar'
s=P('app/src/main')
out=P('localbuild')
out.mkdir(exist_ok=True)
def run(*a):sp.run(list(map(str,a)),check=True)
pins=[line.split() for line in P("checksums.txt").read_text().splitlines()]
for digest,name in pins:
 path=P("deps")/name
 if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest()!=digest:
  raise SystemExit(f"Missing or mismatched {name}. Run python fetch.py")
aars=[P('deps')/n for _,n in pins if n.endswith('.aar')]
for a in aars:
 with zipfile.ZipFile(a) as z:a.with_suffix('.jar').write_bytes(z.read('classes.jar'))
libs=[P('deps')/n for _,n in pins if n.endswith('.jar') and n!='server.jar']+[a.with_suffix('.jar') for a in aars]
assert hashlib.sha256(P('deps/server.jar').read_bytes()).hexdigest()=='deacb991ed2509715160ffdc7907e47b4160eb30d1566217e9047fd5b8850cae'
shutil.copy('deps/server.jar',s/'assets/scrcpy-server.jar')
xml=(s/'AndroidManifest.xml').read_text(encoding='utf8')
xml=re.sub(r'<uses-permission\s+android:name="android.permission.(WRITE_EXTERNAL_STORAGE|READ_EXTERNAL_STORAGE|READ_PHONE_STATE)".*?/>','',xml,flags=re.S)
xml=xml.replace('<manifest ','<manifest package="cn.lanscreen.mobile" android:versionCode="10" android:versionName="1.7.0" ').replace('android:name=".','android:name="com.ghostpanter.scrcpy.')
(out/'AndroidManifest.xml').write_text(xml,encoding='utf8')
run(bt/'aapt2.exe','compile','--dir',s/'res','-o',out/'res.zip')
run(bt/'aapt2.exe','link','-I',jar,'--manifest',out/'AndroidManifest.xml','--min-sdk-version','28','--target-sdk-version','35','--custom-package','com.ghostpanter.scrcpy','--java',out,'-A',s/'assets','-o',out/'base.apk',out/'res.zip')
sources=[p for d in [s/'java',P('vendor/libadb-android/libadb/src/main/java'),out/'com'] for p in d.rglob('*.java') if p.stem not in ['ShizukuHelper','ShellUserService','SettingsActivity','Donate','Main']]
run(jdk/'javac.exe','-encoding','UTF-8','-source','17','-target','17','-classpath',';'.join(map(str,[jar,*libs])),'-d',out/'classes',*sources)
run(jdk/'jar.exe','cf',out/'app.jar','-C',out/'classes','.')
run(jdk/'java.exe','-cp',bt/'lib/d8.jar','com.android.tools.r8.D8','--min-api','28','--lib',jar,'--output',out/'dex.zip',out/'app.jar',*libs)
with zipfile.ZipFile(out/'base.apk','a') as apk:
 for f in [out/'dex.zip',*aars]:
  with zipfile.ZipFile(f) as z:
   for n in z.namelist():
    if n.endswith('.dex') or n.startswith(('jni/arm64-v8a/','jni/x86_64/','jni/armeabi-v7a/','jni/x86/')) and n.endswith('.so'):apk.writestr(n.replace('jni/','lib/'),z.read(n),zipfile.ZIP_DEFLATED)
run(bt/'zipalign.exe','-f','4',out/'base.apk',out/'ready.apk')
key=P(os.environ.get('LANSCREEN_KEYSTORE',out/'dev.jks'))
if not key.exists():run(jdk/'keytool.exe','-genkeypair','-alias','lanscreen','-keyalg','RSA','-keystore',key,'-storepass','android','-keypass','android','-validity','9000','-dname','CN=LanScreen Dev')
run(jdk/'java.exe','-jar',bt/'lib/apksigner.jar','sign','--ks',key,'--ks-pass','pass:android','--out','LanScreen.apk',out/'ready.apk')
