import sys,unittest,zipfile,io,hashlib
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"tools"))
import shader_cache_identity as sh
class Cache(unittest.TestCase):
 def test_historical_and_sdl_epoch(self):
  data={n:n.encode() for n in sh.apk_inputs(sh.FORMAT_SDL).values()}
  def digest(v):return hashlib.sha256(v).hexdigest()
  payload={k:digest(v) for k,v in data.items()}
  old=sh.identity(payload);new=sh.identity(payload,sh.FORMAT_SDL)
  changed={**payload,"lib/arm64-v8a/libSDL3.so":digest(b"new")}
  self.assertEqual(sh.identity(changed),old)
  self.assertNotEqual(sh.identity(changed,sh.FORMAT_SDL),new)
  self.assertNotEqual(old["identity"],new["identity"])
  def archive(marker,content):
   mem=io.BytesIO()
   with zipfile.ZipFile(mem,"w") as z:
    for n,b in content.items():z.writestr(n,b)
    z.writestr(sh.MARKER,(marker["identity"]+"\n").encode())
   mem.seek(0)
   with zipfile.ZipFile(mem) as z:return sh.archive_marker(z)
  self.assertEqual(archive(old,data),old)
  self.assertEqual(archive(new,data),new)
  self.assertEqual(archive(old,{k:v for k,v in data.items() if k!="lib/arm64-v8a/libSDL3.so"}),old)
  self.assertRaises(ValueError,archive,new,{**data,"lib/arm64-v8a/libSDL3.so":b"new"})
  self.assertRaises(ValueError,archive,new,{k:v for k,v in data.items() if k!="lib/arm64-v8a/libSDL3.so"})
if __name__=="__main__":unittest.main()
