"""Exercise the actual RECORD, camp writer, slider and saveData with a fake SD.
Run with Python 3 on Linux. All source injection stays in a temporary directory.
"""
from pathlib import Path
import shutil
import subprocess
import tempfile

src = Path(__file__).resolve().parents[2]
main = (src / 'src/main.cpp').read_text()
a=main.index('  bool saveData(){', main.index('struct SliderSaveActions'))
b=main.index('  bool saveSession()',a)
retry=main[main.index('  const bool retryPoint ='):main.index('  if(!g_sliderOff.busy())')]
driver = Path('test_host/gps/recovery.cpp')
text = (src / driver).read_text()
case=r'''
void recordToOff() {
  struct Actions {
    unsigned sessions=0,logs=0;
    bool abortInactive() {return true;}
    %DATA%
    bool saveSession() {++sessions;return true;}
    bool flushLogs() {++logs;return true;}
  };
  for(bool alt : {false,true}) for(unsigned fault=0;fault<6;++fault) {
    g_sdError=false;
    storage::restoreCampHead(nullptr);
    start(0,10,81,alt);
    P.stepDet.setCount(0);
    P.power.config().logCampS=60;
    for(int i=0;i<5;i++)tick(Silence,false);
    assert(P.recording && P.campN==1);
    SD.refuseFurtherWrites=true;
    for(int attempt=0;attempt<2;attempt++) {
      assert(commitMeasurementRecording(false)==proto::ACK_BUSY);
      assert(g_sdError.pending() && P.campN==1 && P.recording);
    }
    Actions actions;
    poweroff::Slider g_sliderOff;
    g_sliderOff.begin(true,0);
    auto edge=[&](bool on,uint32_t ms) {
      %RETRY%
    };
    edge(false,100); edge(false,150);
    assert(!g_sliderOff.save(poweroff::OtaPhase::None,false,actions));
    assert(g_sliderOff.state()==poweroff::State::Failed);
    assert(!P.recording && g_sdError.pending() && P.campN==2);
    assert(actions.sessions==0 && actions.logs==0);
    edge(true,400); edge(true,450);
    assert(g_sliderOff.state()==poweroff::State::Failed);
    SD.refuseFurtherWrites=fault==1;
    if(fault==2)SD.shortCsv=1;
    if(fault==3)SD.shortRead=1;
    if(fault==4)SD.data[track].assign(5,0xf5);
    if(fault==5)g_sdError=true;
    edge(false,600);edge(false,650);
    const bool success=g_sliderOff.save(poweroff::OtaPhase::None,false,actions);
    printf("track=%s fault=%u released=%u queued=%u count=%u sessions=%u logs=%u\n",alt?"alt":"old",fault,success,P.campN,storage::pointCount(),actions.sessions,actions.logs);
    assert(success==(fault==0));
    assert(actions.sessions==unsigned(success) && actions.logs==unsigned(success));
    assert(!P.recording);
    if (success) {
      assert(!g_sdError && !P.campN && storage::pointCount()==2 && storage::verifyClosedCheckpoint());
      assert(SD.data[track].size()==2u*(alt?proto::POINT_ALT_SIZE:proto::POINT_SIZE));
    } else assert(g_sliderOff.state()==poweroff::State::Failed);
  }
  puts("PASS: RECORD -> ACK_BUSY twice -> OFF failure -> ON -> second OFF, no duplicate final point");
}
'''.replace('%DATA%',main[a:b]).replace('%RETRY%',retry)
text='#include "power_off.h"\n'+text.replace('int main() {',case+'\nint main() { recordToOff();return 0;')
with tempfile.TemporaryDirectory() as tmp:
    r = Path(tmp)
    for folder in ('src', 'test_host', 'lib', 'include'):
        shutil.copytree(src / folder, r / folder)
    (r / driver).write_text(text)
    subprocess.run(['bash', 'test_host/gps/check.sh'], cwd=r, check=True)
