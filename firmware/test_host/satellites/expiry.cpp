#include "fixture.h"

static const char* gsa="GPGSA,A,3,03,06,09,12,15,18,,,,,,,1.6,0.8,1.3,1";
static const char* single="GPGSV,1,1,01,03,40,100,41,0";
static const char* first="GPGSV,2,1,05,03,40,100,29,06,40,100,42,09,40,100,41,12,40,100,42,0";
static const char* last="GPGSV,2,2,05,15,40,100,38,0";

static void report(unsigned count,int used,int snr){
  const auto b=packet();
  assert(b.size()==3+count*4 && uint8_t(b[2])==count);
  if (count) assert(b[6]==used && b[5]==snr);
}
static void ages(uint32_t base){
  gps::receiver.reset();
  host.now=base;
  sentence(gsa);
  sentence(single);
  report(1,1,41);
  host.now+=3000;
  report(1,1,41);
  ++host.now;
  report(1,0,41);
  assert(!gps::parser().snrFresh(0,host.now));
  host.now=base+9000;
  sentence("BDGSV,1,1,01,22,45,200,35,0");
  sentence(gsa);
  report(2,1,41);
  host.now=base+10000;
  sentence(first);
  report(2,1,41); // A fragment never replaces the last complete report.
  assert(!gps::parser().snrFresh(0,host.now));
  ++host.now;
  report(1,0,35);
  assert(gps::parser().satCount()==2); // Raw input to position checks unchanged.
  sentence(last);
  report(6,1,29);
  assert(gps::parser().snrFresh(0,host.now));
  host.now+=10001;
  report(0,0,0);
  sentence(single);
  report(1,0,41);
  sentence(gsa);
  report(1,1,41);
  gps::receiver.resetForPowerCycle();
  report(0,0,0);
}
static void crowdedSky(){
  gps::receiver.reset();
  host.now=200;
  for(const char* sys:{"GP","GB","GL","GA"}) {
    const std::string name=sys;
    if (name=="GL" || name=="GA")
      sentence(name+"GSA,A,3,01,02,03,04,05,06,07,08,09,10,11,12,1.6,0.8,1.3");
    for(unsigned part=0;part<4;++part){
      std::string gsv=name+"GSV,4,"+std::to_string(part+1)+",16";
      for(unsigned j=0;j<4;++j) gsv+=","+std::to_string(part*4+j+1)+",45,100,34";
      sentence(gsv);
    }
  }
  assert(gps::parser().satCount()==32);
  assert(gps::parser().satellitesInView(host.now)==64);
  const auto b=packet();
  assert(b.size()==99 && b[2]==24);
  for(unsigned i=0;i<24;++i) {
    assert(unsigned(b[3+4*i])==2+i/12);
    assert(b[6+4*i]==1);
  }
  host.now+=10001;
  sentence("GAGSV,1,1,01,14,35,100,39");
  assert(gps::parser().satellitesInView(host.now)==1);
  report(1,0,39);
}
int main(){

  host.now=0;
  connect();
  for(uint32_t base:{0u,UINT32_MAX-9000,UINT32_MAX-2200}) ages(base);
  crowdedSky();
  puts("PASS: GSV and GSA ages, partial update, recovery, receiver off, independent systems, rollover");
}
