#include "fixture.h"
#include <algorithm>

static void feed(unsigned count,unsigned usedMask){
  gps::receiver.reset();
  const char* names[]={"GP","GB","GL","GA"};
  for(unsigned sys=0;sys<4 && count>sys*8;++sys) {
    std::string name=names[sys];
    unsigned n=std::min(count-sys*8,8u);
    std::string gsa=name+"GSA,A,3";
    for(unsigned i=0;i<12;++i) {
      gsa+=",";
      if(i<n && usedMask&(1u<<(sys*8+i))) gsa+=std::to_string(i+1);
    }
    sentence(gsa+",1.2,0.8,1.0");
    const auto parts=(n+3)/4;
    for(unsigned part=0;part<parts;++part) {
      std::string gsv=name+"GSV,"+std::to_string(parts)+","+std::to_string(part+1)+","+std::to_string(n);
      for(unsigned i=part*4;i<std::min(n,part*4+4);++i)
        gsv+=","+std::to_string(i+1)+",50,120,"+std::to_string(i+30);
      sentence(gsv);
    }
  }
  assert(gps::parser().satCount()==count);
}

static void check(unsigned count,unsigned usedMask,unsigned mtu){
  host.mtu=mtu;
  const auto bytes=packet();
  const auto n=std::min({(mtu-6)/4,24u,count});
  assert(bytes.size()+3<=mtu);
  assert(bytes.size()==3+4*n && uint8_t(bytes[1])==proto::MSG_SATS && uint8_t(bytes[2])==n);
  unsigned used=0,totalUsed=0,previous=0;
  for(unsigned i=0;i<count;++i) if(usedMask&(1u<<i)) ++totalUsed;
  for(unsigned i=0;i<n;++i){
    const auto record=reinterpret_cast<const uint8_t*>(bytes.data())+3+i*4;
    const unsigned id=record[0]*8+record[1];
    assert(id>previous && id<=count);
    previous=id;
    assert(record[2]==29+record[1]);
    assert(record[3]==bool(usedMask&(1u<<(id-1))));
    used+=record[3];
  }
  assert(used==std::min(totalUsed,n));
}

int main(){
  host.now=1000;
  assert(packet().empty());
  connect();
  for(unsigned count=0;count<=32;++count)
    for(unsigned mask:{0u,0xffffffffu,0xff000000u,0xaaaaaaaa,0x90000001}) {
      feed(count,mask);
      for(unsigned mtu=23;mtu<=247;++mtu)check(count,mask,mtu);
    }
  host.mtu=0;
  assert(packet().empty());
  puts("PASS: SATS fits MTU 23..247, with used satellites retained and original order preserved");
}
