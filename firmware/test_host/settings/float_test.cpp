#include "fixture.h"
int main() {
  const float sea=1002.37f,stride=0.93f,heading=-8.99f;
  for (size_t size=1;size<=5;++size) {
    g_prefs={};
    g_prefs.putBool("bc",true);
    for (const auto& pair:{std::make_pair("sl",sea),std::make_pair("stride",stride),std::make_pair("heading",heading)}) {
      uint8_t bytes[5]={};
      memcpy(bytes,&pair.second,sizeof(pair.second));
      g_prefs.putBytes(pair.first,bytes,size);
    }
    reboot();
    printf("width=%zu sl=%.4f valid=%u stride=%.6f heading=%.5f\n",size,S.seaLevelHpa,S.baroCalibrated,S.strideM,S.headingOffset);
    fflush(stdout);
    if (size==4)
      assert(S.seaLevelHpa==sea && S.baroCalibrated && S.strideM==stride && S.headingOffset==heading);
    else {
      assert(S.seaLevelHpa==DEF_SEA_LEVEL_HPA && !S.baroCalibrated);
      assert(S.strideM==.75f && S.headingOffset==0);
    }
  }
  g_prefs={};
  g_prefs.putBool("bc",true);
  reboot();
  assert(S.seaLevelHpa==DEF_SEA_LEVEL_HPA && !S.baroCalibrated);
  g_prefs.putFloat("sl",sea);
  g_prefs.denyRead="sl";
  g_prefs.writes.clear();
  loadSettings();
  assert(!S.baroCalibrated && g_prefs.writes.empty());
  reboot();
  assert(S.seaLevelHpa==sea && S.baroCalibrated);
  puts("PASS: missing, failed read, short and oversized float blobs, restore after temporary failure");
}
