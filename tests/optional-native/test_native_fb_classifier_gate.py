from pathlib import Path
import os,subprocess,tempfile,unittest

class ExactFramebufferDiagnosticTest(unittest.TestCase):
 def test_exact_source(self):
  if not os.environ.get("VN_FB_DIAG_SOURCE"): self.skipTest("set VN_FB_DIAG_SOURCE to the exact staged native source")
  r=Path(os.environ['VN_FB_DIAG_SOURCE']);s=(r/'runtime/gfx/usse.c').read_text();a=s.index('static int fb_primary_reject(');b=s.index('int usse_fragment_fb_reject_reason',a)
  prefix='''#include <assert.h>\n#include <stdio.h>
  typedef struct {int pred_kind,op;} UOp;
  enum {OP_BR=1,OP_KILL,OP_DEPTHF,OP_LDST,OP_UNSUPPORTED};
  enum {USSE_FBR_UNASKED,USSE_FBR_OK,USSE_FBR_TYPE,USSE_FBR_PRED,USSE_FBR_BRANCH,USSE_FBR_KILL,USSE_FBR_DEPTH,USSE_FBR_LDST,USSE_FBR_OP};\n'''
  suffix='''int main(void){for(int op=0;op<64;op++)for(int pred=0;pred<8;pred++){UOp u={pred,op};const UOp*o=&u;int old=o->pred_kind||o->op==OP_BR||o->op==OP_KILL||o->op==OP_DEPTHF||o->op==OP_LDST||o->op==OP_UNSUPPORTED;assert((fb_primary_reject(o)!=USSE_FBR_OK)==old);}puts("512 unchanged classifier early-reject decisions");}\n'''
  with tempfile.TemporaryDirectory() as t:
   p=Path(t);(p/'t.c').write_text(prefix+s[a:b]+suffix);subprocess.run(['cc','-std=c11','-Wall','-Wextra','-Werror',str(p/'t.c'),'-o',str(p/'t')],check=True);subprocess.run([str(p/'t')],check=True)

if __name__ == "__main__": unittest.main()
