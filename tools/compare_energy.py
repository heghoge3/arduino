#!/usr/bin/env python3
"""Compare firmware 0.1.65 to a local energy branch. Run in firmware/ on Linux.
Requires both revisions, git, tar, bash and g++. No changes to the checkout.
Uses the same synthetic signals and the same test driver on both revisions.
"""
from pathlib import Path
import tempfile
import subprocess
import os

if not __debug__:
    raise SystemExit("Run without -O to keep the comparison checks enabled")
cwd=Path.cwd()
fixture=Path('test_host/gps/recovery.cpp').read_text()
# The ordinary camp suite contains checks only present in the new version.
# The shared hourProfiles() below is the sole entry point for this comparison.
fixture=fixture[:fixture.index('void quietCampSchedule()')] + 'void quietCampSchedule() {}\n' + fixture[fixture.index('void powerSchedule()'):]
fixture=fixture.replace('campsleep::Stats g_campStats{};', '[[maybe_unused]] campsleep::Stats g_campStats{};')
start=fixture.index('void hourProfiles() {')
end=fixture.index('void profile()', start)
fixture=fixture[:start]+'''void hourProfiles() {
  int n=0;
  auto save=[&]{
    flushCamp();
    assert(storage::verifyClosedCheckpoint());
    auto& bytes=SD.data[track];
    assert(bytes.size() && storage::pointCount());
    auto file=std::to_string(++n)+".track";
    FILE* fp=fopen(file.c_str(),"wb");
    assert(fp && fwrite(bytes.data(),1,bytes.size(),fp)==bytes.size());
    fclose(fp);
    printf("%d %u %u %u %zu\\n",n,storage::pointCount(),powered,Serial1.starts,bytes.size());
  };
  for (bool alt : {false,true}) for(unsigned period:{0,15,30,60,120,300,600}) {
    for(unsigned charge:{80,12,4}) {
      if(charge!=80 && period!=60) continue;
      for(Signal signal:{Sky,Silence,Poor,Walking}) {
        start(period,10,charge,alt);
        N.env={true,16,16,45,1000,120,20};
        while(t<3600) tick(signal);
        save();
      }
    }
  }
  for(unsigned interval:{1,37,60,600}) {
    start(0,10,80,true);
    P.stepDet.setCount(0);
    P.power.config().logCampS=interval;
    N.env={true,16,16,45,1000,120,20};
    quietAltitude=true;
    g_campMotion.reset();
    g_cadence.sampled();
    S.beaconS=30;
    P.nextBeaconAt=hikeId+17;
    while(t<3600) {
      for(unsigned i=0;i<25;++i)
        g_campMotion.sample(millis()-960+i*40,0,0,1,false);
      bool beacon=clockx::now()==P.nextBeaconAt;
      tick(Silence,false);
      if(beacon) P.nextBeaconAt+=60;
    }
    save();
    printf("CAMP %u: env %u, pwr %u\\n",interval,sensors::envReads,sensors::powerReads);
  }
}
''' +fixture[end:]

def run(ref, driver):
    with tempfile.TemporaryDirectory() as tmp:
        with subprocess.Popen(['git','archive',ref,'firmware/src','firmware/lib',
                               'firmware/test_host','firmware/include'],
                              cwd=cwd.parent,stdout=subprocess.PIPE) as archive:
            subprocess.run(['tar','-x','-C',tmp],stdin=archive.stdout,check=True)
            if archive.wait()!=0:
                raise RuntimeError(f'Could not export {ref}')
        target=Path(tmp)/'firmware'
        # Older receivers expose a bool latch in place of WriteFault.
        if 'class WriteFault' not in (target/'src/storage.h').read_text():
            driver=driver.replace('storage::WriteFault g_sdError;', 'bool g_sdError;')
        (target/'test_host/gps/recovery.cpp').write_text(driver)
        result=subprocess.check_output(['bash','test_host/gps/check.sh'],cwd=target,
                                       env=dict(os.environ,GPS_HOURS="1"),text=True)
        return result,{p.stem:p.read_bytes() for p in target.glob('*.track')}


refs=['119469fabdacc0b3e58f67dbe4e67cd628c7dfdb','HEAD']
tracks=[]
for ref in refs:
    result, output=run(ref,fixture)
    tracks.append(output)
    print(ref, len(output), "tracks,", sum(map(len,output.values())), "bytes,",
          sum(int(s.split()[1]) for s in result.splitlines() if s[0].isdigit()), "points")
    for line in result.splitlines():
        if line.startswith("CAMP"):
            print(line)
assert len(tracks[0])==len(tracks[1])==76
different=[k for k,v in tracks[0].items() if v!=tracks[1][k]]
assert not different, different
print('Byte-for-byte identical track output in 76 one-hour cases including 4 stationary windows')

fixture=fixture.replace('Env readEnv() { ++envReads; return N.env; }','''int model=0;
Env readEnv() {
  ++envReads;
  const float temp=18+3*sinf(t*.001f);
  const float hum=65+5*cosf(t*.002f);
  float pressure=1000.f-t*(1.6f/3600)+.002f*sinf(t*.8f);
  if(model==1 && t%600==303) pressure+=.08f;
  if(model>=3 && t%600==300+unsigned(model-3)) pressure+=.08f;
  if(model==2 && t>=7201 && t<7351) pressure-=.04f*(t-7201);
  if(model==2 && t>=7351) pressure-=6.f;
  return {true,temp,temp-.4f,hum,pressure,(1000-pressure)*8,21};
}''').replace('void updatePressureTrend() {}','void updatePressureTrend() {N.trend3h=P.pressHist.observe(N.now,N.env.pressHpa,P.pressHistAt);}')
fixture=fixture[:fixture.index('  int n=0;',fixture.index('void hourProfiles()'))]+'''  for(int m=0;m<63;++m) for(unsigned interval:{37,60,600}) {
    sensors::model=m;
    start(0,10,80,true);
    P.stepDet.setCount(0);
    P.power.config().logCampS=interval;
    N.env={true,16,16,45,1000,120,20};
    quietAltitude=true;
    g_campMotion.reset();
    g_cadence.sampled();
    S.beaconS=30;
    P.nextBeaconAt=hikeId+17;
    while(t<14400) {
      for(unsigned i=0;i<25;++i)
        g_campMotion.sample(millis()-960+i*40,0,0,1,false);
      bool beacon=clockx::now()==P.nextBeaconAt;
      tick(Silence,false);
      if(beacon) P.nextBeaconAt+=60;
    }
    assert(records(interval)==0);
    for (unsigned i=0;i<storage::pointCount();i++) {
      auto point=readAt(i);
      printf("%d %u %u %d %d %u %u %d %d %d %u %.5f\\n",m,interval,point.time-hikeId,point.tempRaw100,
       point.tempCorr100,point.hum100,point.pressPa,point.altBaro10,point.relativeAltM,point.altCorrection10,
       point.altitudeFlags,N.trend3h);
    }
  }
}
''' +fixture[fixture.index('void profile()',fixture.index('void hourProfiles()')):]

records=[]
for ref in refs:
    result,_=run(ref,fixture)
    records.append([s.split() for s in result.splitlines()])
a,b=records
assert len(a)==len(b) and len(a)>400
assert all(x[:8]==y[:8] for x,y in zip(a,b))
print(len(a),'identical stored time, temperature, humidity, pressure and absolute barometric altitude samples')
for model in range(3):
 pairs=[(x,y) for x,y in zip(a,b) if int(x[0])==model]
 print('profile',model,len(pairs),'max delta relative altitude m',max(abs(int(x[8])-int(y[8])) for x,y in pairs),'max delta correction m',max(abs(int(x[9])-int(y[9])) for x,y in pairs)/10,'flags changed',sum(x[10]!=y[10] for x,y in pairs),'last trend max difference hPa',round(max(abs(float(x[11])-float(y[11])) for x,y in pairs),4))
for model in range(3):
    for interval in [37,60,600]:
        pairs=[(x,y) for x,y in zip(a,b) if int(x[0])==model and int(x[1])==interval]
        print('profile',model,'interval',interval,'m range (base then candidate)',
              [(min(int(row[k][8]) for row in pairs),max(int(row[k][8]) for row in pairs)) for k in (0,1)],
              'final m', [int(pairs[-1][k][8]) for k in (0,1)])

print("Additional 60 start phases, one-second +0.08 hPa spikes every 10 min, no movement")
for interval in (37,60,600):
    indices=[i for i,row in enumerate(a) if int(row[0])>=3 and int(row[1])==interval]
    print(interval, "s. Range of maximum absolute height errors over 60 phases (base / candidate)")
    for data in (a,b):
        peaks=[max(abs(int(data[i][8])) for i in indices if int(data[i][0])==m) for m in range(3,63)]
        print("min",min(peaks),"max",max(peaks),"mean",round(sum(peaks)/len(peaks),3))
