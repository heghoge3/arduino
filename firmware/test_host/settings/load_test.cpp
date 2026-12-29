#include "fixture.h"
int main() {
  reboot();
  assert(S.gpsMode==logic::GPS_ALWAYS && S.gpsPulseS==DEF_GPS_PULSE_S);
  assert(S.logMovingS==DEF_LOG_MOVING_S && S.logCampS==DEF_LOG_CAMP_S);
  assert(S.tzMin==180 && S.beaconS==DEF_BEACON_S);
  g_prefs.putUChar("gm",254);
  g_prefs.putUShort("gp",0);
  g_prefs.putUShort("lm",0);
  g_prefs.putUShort("lc",65535);
  g_prefs.putUShort("bs",1);
  g_prefs.putShort("tz",-1440);
  reboot();
  printf("after boot: mode=%u pulse=%u moving=%u camp=%u radio=%u zone=%d\n",
         S.gpsMode,S.gpsPulseS,S.logMovingS,S.logCampS,S.beaconS,S.tzMin);
  fflush(stdout);
  assert(S.gpsMode==logic::GPS_ALWAYS && S.gpsPulseS==DEF_GPS_PULSE_S);
  assert(S.logMovingS==DEF_LOG_MOVING_S && S.logCampS==DEF_LOG_CAMP_S);
  assert(S.tzMin==180 && S.beaconS==DEF_BEACON_S);
  for(unsigned i=0;i<=UINT16_MAX;++i) {
    const auto mode=uint8_t(i);
    const auto offset=int16_t(i);
    g_prefs.putUChar("gm",mode);
    g_prefs.putUShort("gp",i);
    g_prefs.putUShort("lm",i);
    g_prefs.putUShort("lc",i);
    g_prefs.putUShort("bs",i);
    g_prefs.putShort("tz",offset);
    g_prefs.putShort("tempOff",offset);
    reboot();
    const bool pulse=i>=10 && i<=600;
    const bool interval=i>=1 && i<=3600;
    assert(S.gpsMode==(mode<=1 ? unsigned(mode):unsigned(logic::GPS_ALWAYS)));
    assert(S.gpsPulseS==(pulse?i:DEF_GPS_PULSE_S));
    assert(S.logMovingS==(interval?i:DEF_LOG_MOVING_S));
    assert(S.logCampS==(interval?i:DEF_LOG_CAMP_S));
    assert(S.beaconS==(i==0 || pulse?i:DEF_BEACON_S));
    assert(S.tzMin==(offset>=-840 && offset<=840 ? offset:180));
    assert(S.tempOffset100==(offset>=-2000 && offset<=2000 ? offset:0));
    assert(sensors::temperature==S.tempOffset100);
  }
  puts("PASS: 65536 retained settings combinations, custom BLE intervals and hidden radio, zero boot writes");
}
