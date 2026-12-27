#pragma once
#include "mpu_accel.h"

// Only for the explicitly requested, idle-board test. Matching the accel
// data layout does not qualify an unknown chip for routine wake-on-motion.
namespace motionprobe {
enum class Stage : uint8_t { Idle, Place, Warm, Quiet, Tilt, Replace, Countdown, Sleep, Done, Ready, Drain };
enum class Result : uint8_t {
  None, Hike, Phone, Power, Busy, Sensor, Map, Io, Restore, Cancel, Unstable,
  IdleHigh, FalseAlarm, NoTilt, NoMotion, NoPin, Setup, Timer, Early, Unconfirmed, Pass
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
enum Index : uint8_t { Filter, Threshold, PinConfig, Enable };
constexpr uint8_t Registers[]={0x1c,0x1f,0x37,0x38};
constexpr uint8_t Count=sizeof(Registers);

// POD retained in RTC RAM for one diagnostic sleep and its result. No
// address, pointer or writable register number is supplied by the user.
struct Trial {
  Stage stage;
  Result result;
  Detail failure, restoreFailure;
  uint8_t saved[Count], dirty;
  uint8_t initial20, readySamples, readyFlags, readyPins, readyMatches;
  bool have20, readyUnsupported, readyReleased;
  bool readyConfirmed() const { return readyReleased && readySamples==3 && readyMatches>=2; }
  bool motion, signal;
  uint8_t tiltStatus, wakeStatus;
  bool wakePin;
  uint32_t started, entered, last, stable, changed, edgeAt;
  uint64_t sleepAt;
  float scale;
  mpu::Axes anchor,original;
  bool seen, tilted, edgeSeen;
  bool active() const { return stage!=Stage::Idle && stage!=Stage::Done; }
  bool sleeping() const { return stage==Stage::Sleep; }

  void begin(uint32_t now,float counts) {
    *this={};
    started=entered=now;
    last=now-40;
    scale=counts;
    stage=Stage::Place;
  }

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
  template<class Bus> bool writeChecked(Bus& b,unsigned i,uint8_t v,bool reverting=false) {
    const Step step=reverting ? Step::Restore : Step::Set;
    if (i>=Count || !expect(b,reverting ? Step::Restore : Step::Id,mpu::IdentityRegister,0x72)) return false;
    dirty |= 1u<<i; // A failed ACK can still mean the chip accepted a write.
    if (!b.set(Registers[i],v)) return failed(step,Fault::Write,Registers[i],v);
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
    for (int i=Count-1;i>=0;--i) {
      if ((dirty & (1u<<i)) && writeChecked(b,i,saved[i],true)) dirty &= ~(1u<<i);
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
    for (unsigned i=0;i<Count;++i) if (!read(b,Step::Save,Registers[i],saved[i])) return Result::Io;
    // Require an idle interrupt configuration. Never overwrite another owner,
    // self-test, range, power, gyro, auxiliary bus or reset bits.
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
    return expect(b,step,mpu::IdentityRegister,0x72) && expect(b,step,0x38,mask) &&
           expect(b,step,0x37,0x20) && read(b,step,Status,v);
  }

  template<class Bus> void tick(Bus& b,uint32_t now) {
    if (!active() || sleeping() || now-last<40) return;
    last=now;
    const uint32_t age=now-entered;
    if (now-started>=40000 || age>=12000) {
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
        if (!writeChecked(b,Filter,uint8_t(saved[Filter]|4)) ||
            (saved[Threshold]!=20 && !writeChecked(b,Threshold,20)) ||
            !writeChecked(b,Enable,Mot)) { finish(b,Result::Io); return; }
        stage=Stage::Warm; entered=now;
        break;
      }
      case Stage::Warm:
        if (age<500) break;
        if (!status(b,flags)) { finish(b,Result::Io); return; }
        original=anchor=a; stage=Stage::Quiet; entered=now;
        break;
      case Stage::Quiet:
      case Stage::Countdown: {
        const bool high=b.high(); // sample GPIO before INT_STATUS clears the latch
        if (!status(b,flags)) { finish(b,Result::Io); return; }
        if (high || (flags&Mot) || delta2(a)>0.06f*0.06f) {
          finish(b,Result::FalseAlarm); return;
        }
        if (age >= (stage==Stage::Quiet ? 2000u : 3500u)) {
          stage=stage==Stage::Quiet ? Stage::Tilt : Stage::Sleep;
          entered=now;
        }
        break;
      }
      case Stage::Tilt: {
        // Reject a stale latch left over from handling the device before
        // the prompt. Allow the interrupt to precede a deliberate tilt.
        if (!tilted && edgeSeen && now-edgeAt>500) { finish(b,Result::FalseAlarm); return; }
        if (!tilted && delta2(a)>=0.15f*0.15f) { tilted=true; changed=now; }
        const bool pin=b.high();
        if (!status(b,flags)) { finish(b,Result::Io); return; }
        if (!edgeSeen && (pin || (flags&Mot))) { edgeSeen=true; edgeAt=now; }
        if (flags&Mot) {
          if (!motion || pin) { tiltStatus=flags; signal=pin; }
          motion=true;
        } else if (!motion && pin) signal=true;
        if (!tilted || now-changed<200) break;
        if (!motion || !signal) { finish(b,!motion ? Result::NoMotion : Result::NoPin); return; }
        seen=false; stage=Stage::Replace; entered=now;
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
    else if (motion && signal && wakePin && (wakeStatus&Mot)) why=Result::Pass;
    finish(b,why);
  }
};
} // namespace motionprobe
