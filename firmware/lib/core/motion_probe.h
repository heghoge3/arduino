#pragma once
#include "mpu_accel.h"

// Only for the explicitly requested, idle-board test. Matching the accel
// data layout does not qualify an unknown chip for routine wake-on-motion.
namespace motionprobe {
enum class Stage : uint8_t { Idle, Place, Warm, Quiet, Tilt, Replace, Countdown, Sleep, Done, Ready, Drain, TiltWarm };
enum class Result : uint8_t {
  None, Hike, Phone, Power, Busy, Sensor, Map, Io, Restore, Cancel, Unstable,
  IdleHigh, FalseAlarm, NoTilt, NoMotion, NoPin, Setup, Timer, Early, Unconfirmed, Pass, Unsupported
};
enum class Wake : uint8_t { External, Timer, Other };
enum class Step : uint8_t { None, Axes, Id, Save, Set, Verify, Check, BeforeSleep, Wake, Restore };
enum class Fault : uint8_t { None, Read, Write, Different, InvalidAxes, Map, Probe };

// Only copy values actually obtained. Zero and 0xff are both valid bytes.
// Keep the failure preceding cleanup, even if cleanup itself also fails.
struct Detail {
  Step step;
  Fault fault;
  Stage phase;
  uint8_t reg, expected, actual;
  bool hasExpected, hasActual;
};
constexpr unsigned SleepSeconds=12;
constexpr uint8_t Status=0x3a, Mot=0x40, DataReady=0x01;
// Only these registers can be written, including during recovery. The
// reported 0x72 part read back 0x01 after a write of 0x05 to 0x20.
enum Index : uint8_t { Filter, Threshold, PinConfig, Enable, Power, AxesPower, AccelConfig2, Rate, Intel };
constexpr uint8_t Registers[]={0x1c,0x1f,0x37,0x38,0x6b,0x6c,0x1d,0x1e,0x69};
constexpr uint8_t WomThreshold=0x26, WomPin=0xa0, WomIntel=0xc0, WomRate=7;
constexpr uint8_t WomFilter=1, WomGyroOff=7, WomAwake=8, WomCycle=0x28;
constexpr uint8_t Count=sizeof(Registers);
static_assert(Count<=16,"restore mask overflow");
// Historical MPU6050 sweep. Retained for old results and regression tests.
// The 0x72 screen now starts only the separate MPU6500-style WOM probe.
constexpr uint8_t Thresholds[]={20,10,5,1};
constexpr uint8_t Profiles=5*sizeof(Thresholds), NoProfile=255;
constexpr uint32_t TrialTimeoutMs=120000;
constexpr uint8_t thresholdOf(unsigned i) { return Thresholds[i%sizeof(Thresholds)]; }
constexpr uint8_t filterOf(unsigned i) { return 4-i/sizeof(Thresholds); }
constexpr uint32_t bitFor(unsigned i) { return i<Profiles ? uint32_t(1)<<i : 0; }
static_assert(Profiles<=32,"profile bit mask overflow");

// POD retained in RTC RAM for one diagnostic sleep and its result. No
// address, pointer or writable register number is supplied by the user.
struct Trial {
  Stage stage;
  Result result;
  Detail failure, restoreFailure;
  uint8_t saved[Count];
  uint16_t dirty;
  bool wom;
  uint8_t initial20, readySamples, readyFlags, readyPins, readyMatches;
  bool have20, readyUnsupported, readyReleased;
  bool readyConfirmed() const { return readyReleased && readySamples==3 && readyMatches>=2; }
  bool motion, signal;
  uint8_t index, limit, selected, bestStatus;
  uint32_t quietMask, skipped, tried, passed, motionMask, pinMask, staleMask;
  bool noisy;
  uint8_t tiltStatus, wakeStatus;
  bool wakePin;
  uint32_t started, entered, last, stable, changed, edgeAt;
  uint64_t sleepAt;
  float scale;
  mpu::Axes anchor,original;
  bool seen, tilted, edgeSeen;
  bool active() const { return stage!=Stage::Idle && stage!=Stage::Done; }
  bool sleeping() const { return stage==Stage::Sleep; }

  void begin(uint32_t now,float counts,uint8_t count=Profiles) {
    *this={};
    selected=NoProfile;
    limit=(count && count<=Profiles) ? count : Profiles;
    started=entered=now;
    last=now-40;
    scale=counts;
    stage=Stage::Place;
  }

  void beginWom(uint32_t now,float counts) {
    begin(now,counts,1);
    wom=true;
  }
  template<class Bus> bool asserted(Bus& b) const { return b.high()!=wom; }

  bool failed(Step step,Fault fault,uint8_t reg,int expected=-1,int actual=-1) {
    Detail& d=step==Step::Restore ? restoreFailure : failure;
    if (d.fault==Fault::None) {
      d={step,fault,stage,reg,uint8_t(expected<0 ? 0 : expected),
         uint8_t(actual<0 ? 0 : actual),expected>=0,actual>=0};
    }
    return false;
  }
  template<class Bus> bool read(Bus& b,Step step,uint8_t reg,uint8_t& value) {
    return b.reg(reg,value) || failed(step,Fault::Read,reg);
  }
  template<class Bus> bool expect(Bus& b,Step step,uint8_t reg,uint8_t expected) {
    uint8_t actual;
    if (!b.reg(reg,actual)) return failed(step,Fault::Read,reg,expected);
    return actual==expected || failed(step,Fault::Different,reg,expected,actual);
  }
  template<class Bus> bool writeChecked(Bus& b,unsigned i,uint8_t v,bool reverting=false,bool optional=false) {
    const Step step=reverting ? Step::Restore : Step::Set;
    if (i>=Count || !expect(b,reverting ? Step::Restore : Step::Id,mpu::IdentityRegister,0x72)) return false;
    dirty |= 1u<<i; // A failed ACK can still mean the chip accepted a write.
    if (!b.set(Registers[i],v)) return failed(step,Fault::Write,Registers[i],v);
    // An unimplemented profile field can be skipped only with IRQs off.
    // A changed range/self-test bit, bus error or restore mismatch is fatal.
    if (optional && !reverting && (i==Filter || i==Threshold)) {
      uint8_t actual;
      if (!b.reg(Registers[i],actual)) return failed(Step::Verify,Fault::Read,Registers[i],v);
      if (actual==v) return true;
      if (i==Filter && ((actual^v)&0xf8)) return failed(Step::Verify,Fault::Different,Registers[i],v,actual);
      skipped|=bitFor(index);
      // Still in the setup phase. Preserve any failed rollback detail even
      // when the final cleanup later succeeds.
      return writeChecked(b,i,saved[i]);
    }
    // The optional DATA_RDY bit can be absent. Only a verified, fully
    // disabled interrupt mask allows proceeding to the independent MOT test.
    if (!reverting && i==Enable && v==DataReady) {
      uint8_t actual;
      if (!b.reg(Registers[i],actual)) return failed(Step::Verify,Fault::Read,Registers[i],v);
      readyUnsupported=actual==0;
      return readyUnsupported || actual==v || failed(Step::Verify,Fault::Different,Registers[i],v,actual);
    }
    return expect(b,reverting ? Step::Restore : Step::Verify,Registers[i],v);
  }
  template<class Bus> void finish(Bus& b,Result why) {
    // Disable the interrupt first. Continue best-effort on individual errors,
    // always checking identity before a write, even during recovery.
    // Enable is required to have been zero. Stop IRQs and leave CYCLE
    // before restoring the detector, sampling, pin and axis settings.
    const uint16_t touched=dirty;
    const uint8_t order[]={Enable,Power,Intel,Rate,AccelConfig2,PinConfig,Threshold,Filter,AxesPower};
    static_assert(sizeof(order)==Count,"incomplete restore order");
    for (unsigned i:order) {
      if ((dirty & (1u<<i)) && writeChecked(b,i,saved[i],true)) dirty &= ~(1u<<i);
    }
    if (wom && touched) {
      // Check the final state too, not just individual writes. If a
      // register aliases another one on this part, do not claim success.
      for (unsigned i=0;i<Count;++i)
        if (!expect(b,Step::Restore,Registers[i],saved[i])) dirty|=1u<<i;
    }
    result=dirty ? Result::Restore : why;
    stage=Stage::Done;
  }

  template<class Bus> Result startReady(Bus& b) {
    uint8_t pwr,axes;
    // Observe the existing three reads without issuing extra I2C transactions.
    struct IdCheck {
      Trial& t;
      Bus& bus;
      void wait() { bus.wait(); }
      bool probe(uint8_t addr) {
        return bus.probe(addr) || t.failed(Step::Id,Fault::Probe,addr);
      }
      bool read(uint8_t addr,uint8_t reg,bool stop,uint8_t& value) {
        if (!bus.read(addr,reg,stop,value)) return t.failed(Step::Id,Fault::Read,reg,0x72);
        if (value!=0x72) t.failed(Step::Id,Fault::Different,reg,0x72,value);
        return true;
      }
    } id{*this,b};
    if (!mpu::identify(id).candidate72()) return Result::Sensor;
    if (!read(b,Step::Save,0x6b,pwr) || !read(b,Step::Save,0x6c,axes)) return Result::Io;
    have20=read(b,Step::Save,0x20,initial20);
    if (!have20) return Result::Io;
    for (unsigned i=0;i<(wom ? Count : uint8_t(Power));++i)
      if (!read(b,Step::Save,Registers[i],saved[i])) return Result::Io;
    if (wom) {
      // No reset or FIFO/auxiliary-bus writes on an unidentified part.
      uint8_t fifo,user;
      if (!read(b,Step::Save,0x23,fifo) || !read(b,Step::Save,0x6a,user)) return Result::Io;
      if (fifo) failed(Step::Save,Fault::Map,0x23,0,fifo);
      else if (user) failed(Step::Save,Fault::Map,0x6a,0,user);
      else if (saved[Power]!=pwr) failed(Step::Save,Fault::Different,0x6b,pwr,saved[Power]);
      else if (saved[AxesPower]!=axes) failed(Step::Save,Fault::Different,0x6c,axes,saved[AxesPower]);
      else if (saved[Filter]) failed(Step::Save,Fault::Map,0x1c,0,saved[Filter]);
      else if (saved[AccelConfig2]&0xf0) failed(Step::Save,Fault::Map,0x1d,-1,saved[AccelConfig2]);
      else if (saved[Rate]&0xf0) failed(Step::Save,Fault::Map,0x1e,-1,saved[Rate]);
      else if (saved[Intel]) failed(Step::Save,Fault::Map,0x69,0,saved[Intel]);
    }
    // Require an idle interrupt configuration. Never overwrite another owner,
    // self-test, range, auxiliary bus or reset bits.
    if ((pwr&0xf0) || (pwr&7)>5) failed(Step::Save,Fault::Map,0x6b,-1,pwr);
    else if (axes&0xf8) failed(Step::Save,Fault::Map,0x6c,-1,axes);
    else if ((saved[Filter]&0xe7) || scale!=float(16384>>(saved[Filter]>>3)))
      failed(Step::Save,Fault::Map,0x1c,-1,saved[Filter]);
    else if (saved[PinConfig]) failed(Step::Save,Fault::Map,0x37,0,saved[PinConfig]);
    else if (saved[Enable]) failed(Step::Save,Fault::Map,0x38,0,saved[Enable]);
    if (failure.fault!=Fault::None) return Result::Map;
    if (b.high()) return Result::IdleHigh;
    uint8_t stale;
    if (!writeChecked(b,PinConfig,0x20) || !read(b,Step::Check,Status,stale)) return Result::Io;
    if (b.high()) return Result::IdleHigh;
    if (!writeChecked(b,Enable,DataReady)) return Result::Io;
    if (readyUnsupported && !read(b,Step::Check,Status,stale)) return Result::Io;
    return Result::None;
  }

  float delta2(const mpu::Axes& a,const mpu::Axes& ref) const {
    float x=float(a.x)-ref.x,y=float(a.y)-ref.y,z=float(a.z)-ref.z;
    return (x*x+y*y+z*z)/(scale*scale);
  }
  float delta2(const mpu::Axes& a) const { return delta2(a,anchor); }
  bool atRest(const mpu::Axes& a,uint32_t now) {
    const float n=a.normSquared(scale);
    if (!seen || n<0.80f*0.80f || n>1.20f*1.20f || delta2(a)>0.045f*0.045f) {
      anchor=a; stable=now; seen=true;
      return false;
    }
    return now-stable>=1500;
  }
  template<class Bus> bool status(Bus& b,uint8_t& v,Step step=Step::Check,uint8_t mask=Mot) {
    // INT_STATUS clears the motion latch. Never read it again for the report.
    if (wom && mask==Mot)
      return expect(b,step,mpu::IdentityRegister,0x72) &&
             expect(b,step,0x38,Mot) && expect(b,step,0x37,WomPin) &&
             expect(b,step,0x69,WomIntel) && expect(b,step,0x1f,WomThreshold) &&
             expect(b,step,0x1c,saved[Filter]) && expect(b,step,0x1d,WomFilter) &&
             expect(b,step,0x1e,WomRate) && expect(b,step,0x6b,WomCycle) &&
             expect(b,step,0x6c,WomGyroOff) && read(b,step,Status,v);
    return expect(b,step,mpu::IdentityRegister,0x72) && expect(b,step,0x38,mask) &&
           expect(b,step,0x37,0x20) &&
           (mask!=Mot || (expect(b,step,0x1c,uint8_t(saved[Filter]|filterOf(index))) &&
                          expect(b,step,0x1f,thresholdOf(index)))) &&
           read(b,step,Status,v);
  }

  // Change a profile with IRQs off. Read and discard the old latch before
  // enabling MOT. A later warm-up tick drains any start-up transients.
  template<class Bus> bool configure(Bus& b,bool optional) {
    uint8_t stale;
    if (wom) {
      // MPU6500-style WOM sequence from SmartBand (see docs/firmware-v2.md).
      // 0x69 here is the ACCEL_INTEL_CTRL register on the accel itself.
      // IRQs off, normal +/-2g and FIFO off have already been verified.
      return writeChecked(b,Power,WomAwake) && writeChecked(b,AxesPower,WomGyroOff) &&
             writeChecked(b,AccelConfig2,WomFilter) && writeChecked(b,Threshold,WomThreshold) &&
             writeChecked(b,PinConfig,WomPin) && writeChecked(b,Intel,WomIntel) &&
             read(b,Step::Check,Status,stale) && writeChecked(b,Enable,Mot) &&
             writeChecked(b,Rate,WomRate) && writeChecked(b,Power,WomCycle);
    }
    const uint8_t thr=thresholdOf(index);
    if (stage!=Stage::Drain && !writeChecked(b,Enable,0)) return false;
    if (!writeChecked(b,Filter,uint8_t(saved[Filter]|filterOf(index)),false,optional)) return false;
    if (skipped & bitFor(index)) return true;
    if ((saved[Threshold]!=thr || (dirty & (1u<<Threshold))) &&
        !writeChecked(b,Threshold,thr,false,optional)) return false;
    if (skipped & bitFor(index)) return true;
    return read(b,Step::Check,Status,stale) && writeChecked(b,Enable,Mot);
  }

  // Two passes allow a single continuous rocking motion, without requiring
  // a separate start or return to the table for each threshold.
  template<class Bus> void advance(Bus& b,uint32_t now,bool moving,uint8_t next) {
    for (index=next;index<limit;++index) {
      if (moving && !(quietMask & bitFor(index))) continue;
      if (!configure(b,limit>1)) { finish(b,Result::Io); return; }
      if (skipped & bitFor(index)) continue;
      stage=moving ? Stage::TiltWarm : Stage::Warm;
      entered=now;
      return;
    }
    if (!moving) {
      if (!quietMask) {
        finish(b,skipped==((uint32_t(1)<<limit)-1) ? Result::Unsupported : Result::FalseAlarm);
        return;
      }
      advance(b,now,true,0);
      return;
    }
    if (!passed) {
      motion=motionMask!=0;
      signal=pinMask!=0;
      finish(b,!tried ? Result::Unsupported : staleMask ? Result::FalseAlarm :
               motion ? Result::NoPin : Result::NoMotion);
      return;
    }
    // Prefer the least sensitive threshold that worked. Keep the original
    // HPF order on ties. Re-arm this exact pair, not the last tested pair.
    index=selected;
    if (limit>1 && !configure(b,false)) { finish(b,Result::Io); return; }
    motion=signal=true; tiltStatus=bestStatus;
    seen=false; stage=Stage::Replace; entered=now;
  }

  template<class Bus> void tick(Bus& b,uint32_t now) {
    if (!active() || sleeping() || now-last<40) return;
    last=now;
    const uint32_t age=now-entered;
    if (now-started>=TrialTimeoutMs || age>=12000) {
      finish(b,stage==Stage::Tilt ? Result::NoTilt : Result::Unstable);
      return;
    }
    mpu::Axes a;
    const bool gotAxes=b.axes(a);
    if (!gotAxes || !a.valid()) {
      failed(Step::Axes,gotAxes ? Fault::InvalidAxes : Fault::Read,0x3b);
      finish(b,Result::Io);
      return;
    }
    uint8_t flags;
    switch (stage) {
      case Stage::Place: {
        if (!atRest(a,now)) break;
        const Result err=startReady(b);
        if (err!=Result::None) { finish(b,err); return; }
        stage=readyUnsupported ? Stage::Drain : Stage::Ready; entered=now;
        break;
      }
      case Stage::Ready: {
        // Sample the line before reading the flag. Never combine evidence
        // from separate samples, or carry it over to the tilt test.
        const bool high=b.high();
        if (!status(b,flags,Step::Check,DataReady)) { finish(b,Result::Io); return; }
        const bool fresh=flags&DataReady;
        readyFlags+=fresh; readyPins+=high; readyMatches+=fresh && high;
        if (++readySamples<3) break;
        if (!writeChecked(b,Enable,0) || !read(b,Step::Check,Status,flags)) {
          finish(b,Result::Io); return;
        }
        stage=Stage::Drain; entered=now;
        break;
      }
      case Stage::Drain: {
        // No DATA_RDY source may remain armed. Check the line with IRQs
        // disabled after a full tick, before changing any MOT settings.
        const bool high=b.high();
        if (!status(b,flags,Step::Check,0)) { finish(b,Result::Io); return; }
        if (high || b.high()) { finish(b,Result::IdleHigh); return; }
        readyReleased=true;
        if (wom && !readyConfirmed()) { finish(b,Result::NoPin); return; }
        original=anchor=a;
        advance(b,now,false,0);
        break;
      }
      case Stage::Warm:
        if (age<400) break;
        if (!status(b,flags)) { finish(b,Result::Io); return; }
        noisy=false; stage=Stage::Quiet; entered=now;
        break;
      case Stage::TiltWarm:
        if (age<320) break;
        if (!status(b,flags)) { finish(b,Result::Io); return; }
        anchor=a;
        motion=signal=tilted=edgeSeen=noisy=false;
        tiltStatus=0;
        stage=Stage::Tilt; entered=now;
        break;
      case Stage::Quiet:
      case Stage::Countdown: {
        const bool pin=asserted(b); // before INT_STATUS clears the latch
        if (!status(b,flags)) { finish(b,Result::Io); return; }
        if (delta2(a)>0.06f*0.06f || (stage==Stage::Countdown && (pin || (flags&Mot)))) {
          finish(b,Result::FalseAlarm); return;
        }
        if (stage==Stage::Countdown) {
          if (age>=3500) { stage=Stage::Sleep; entered=now; }
          break;
        }
        noisy|=pin || (flags&Mot);
        if (noisy && limit==1) { finish(b,Result::FalseAlarm); return; }
        if (age>=720) {
          if (!noisy) quietMask|=bitFor(index);
          if (limit==1) { stage=Stage::TiltWarm; entered=now; }
          else advance(b,now,false,index+1);
        }
        break;
      }
      case Stage::Tilt: {
        // Reject a stale latch left over from handling the device before
        // the prompt. Allow the interrupt to precede a deliberate tilt.
        if (!tilted && edgeSeen && now-edgeAt>500) {
          if (limit==1) { finish(b,Result::FalseAlarm); return; }
          noisy=true;
          staleMask|=bitFor(index);
        }
        if (!tilted && delta2(a)>=0.15f*0.15f) { tilted=true; changed=now; }
        const bool pin=asserted(b);
        if (!status(b,flags)) { finish(b,Result::Io); return; }
        if (!edgeSeen && (pin || (flags&Mot))) { edgeSeen=true; edgeAt=now; }
        if (flags&Mot) {
          if (!motion || pin) { tiltStatus=flags; signal=pin; }
          motion=true;
        } else if (!motion && pin) signal=true;
        if (pin) pinMask|=bitFor(index);
        if (!tilted || now-changed<(wom ? 2000u : 1000u)) break;
        tried|=bitFor(index);
        if (motion) motionMask|=bitFor(index);
        if (!noisy && motion && signal) {
          passed|=bitFor(index);
          if (selected==NoProfile || thresholdOf(index)>thresholdOf(selected)) {
            selected=index; bestStatus=tiltStatus;
          }
        }
        advance(b,now,true,index+1);
        break;
      }
      case Stage::Replace:
        // Holding it steadily on its side is not putting it back down.
        if (delta2(a,original)>0.12f*0.12f) { seen=false; break; }
        if (!atRest(a,now)) break;
        if (!status(b,flags)) { finish(b,Result::Io); return; }
        stage=Stage::Countdown; entered=now; anchor=a;
        break;
      default: break;
    }
  }

  template<class Bus> void wake(Bus& b,Wake cause,uint64_t nowUs) {
    if (!sleeping()) return;
    wakePin=b.high();
    Result why=Result::Unconfirmed;
    if (!status(b,wakeStatus,Step::Wake)) why=Result::Io;
    else if (cause==Wake::Other) why=Result::Cancel;
    else if (cause==Wake::Timer) why=Result::Timer;
    else if (!sleepAt || nowUs<=sleepAt || nowUs-sleepAt>(SleepSeconds+2)*1000000ULL)
      why=Result::Unconfirmed;
    else if (nowUs-sleepAt<1500000) why=Result::Early;
    else if (selected==index && (passed&bitFor(index)) &&
             motion && signal && (wakePin!=wom) && (wakeStatus&Mot)) why=Result::Pass;
    finish(b,why);
  }
};

// Keep the candidate in Trial (RTC RAM). Commit one self-contained NVS
// value only after a real motion wake and a fully verified restoration.
// This is diagnostic history, never an instruction to arm on a hike.
struct History {
  uint8_t confirmed=NoProfile;
  bool womConfirmed=false;
  static constexpr uint32_t womCode=0x72020000u | (uint32_t(WomRate)<<8) | WomThreshold;
  static constexpr uint32_t encode(uint8_t i) {
    return 0x72010000u | (uint32_t(filterOf(i))<<8) | thresholdOf(i);
  }
  template<class Store> void load(Store& s) {
    womConfirmed=s.getUInt("mot72-wom-v1",0)==womCode;
    const uint32_t code=s.getUInt("mot72-v1",0);
    confirmed=NoProfile;
    for (uint8_t i=0;i<Profiles;++i) if (code==encode(i)) confirmed=i;
  }
  template<class Store> bool remember(Store& s,const Trial& t) {
    if (t.stage!=Stage::Done || t.result!=Result::Pass || t.dirty ||
        t.selected>=Profiles || !(t.passed & bitFor(t.selected))) return false;
    if (t.wom) {
      if (t.selected || t.index || !t.readyConfirmed() || t.wakePin || !(t.wakeStatus&Mot)) return false;
      if (womConfirmed) return true;
      if (s.putUInt("mot72-wom-v1",womCode)!=sizeof(womCode) ||
          s.getUInt("mot72-wom-v1",0)!=womCode) return false;
      womConfirmed=true;
      return true;
    }
    if (t.selected==confirmed) return true;
    const uint32_t code=encode(t.selected);
    if (s.putUInt("mot72-v1",code)!=sizeof(code) || s.getUInt("mot72-v1",0)!=code) return false;
    confirmed=t.selected;
    return true;
  }
};
} // namespace motionprobe
