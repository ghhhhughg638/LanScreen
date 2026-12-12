import urllib.request as u,concurrent.futures as c,pathlib
import hashlib
pathlib.Path('deps').mkdir(exist_ok=True)
pins={n:h for h,n in (l.split() for l in pathlib.Path('checksums.txt').read_text().splitlines())}
def fetch(s):
 name,url=s.split()
 for base in ([''] if url.startswith('https') else ['https://repo.maven.apache.org/maven2/','https://maven.aliyun.com/repository/public/']):
  try:
   data=u.urlopen(base+url,timeout=120).read()
   if hashlib.sha256(data).hexdigest()!=pins[name]:raise ValueError('SHA-256 mismatch')
   pathlib.Path('deps/'+name).write_bytes(data);print(name,len(data));return
  except Exception as e:print(name,e)
 raise SystemExit("Download failed: "+name)
with c.ThreadPoolExecutor(10) as pool:list(pool.map(fetch,"""bc.jar org/bouncycastle/bcprov-jdk15to18/1.84/bcprov-jdk15to18-1.84.jar
rtc.aar io/github/webrtc-sdk/android/144.7559.15/android-144.7559.15.aar
zx.jar com/google/zxing/core/3.5.3/core-3.5.3.jar
ann.jar https://maven.aliyun.com/repository/google/androidx/annotation/annotation/1.3.0/annotation-1.3.0.jar
cons.aar org/conscrypt/conscrypt-android/2.6.1/conscrypt-android-2.6.1.aar
spake.aar https://jitpack.io/com/github/MuntashirAkon/spake2-java/spake2-android/2.2.1/spake2-android-2.2.1.aar
server.jar https://github.com/Genymobile/scrcpy/releases/download/v4.1/scrcpy-server-v4.1""".splitlines()))
