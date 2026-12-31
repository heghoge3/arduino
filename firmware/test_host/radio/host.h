#pragma once
#include "config.h"
#include "radio.h"
#include <atomic>
#include <cassert>
#include <cstdio>
#include <cstring>
#include <deque>
#include <string>
#include <vector>

// Deterministic host clock and BLE/RTOS stand-ins. No connection or RF output.
struct Host {
  uint32_t now=0;
  bool active=false,linked=false,pending=false,queueOk=true;
  unsigned starts=0,stops=0,packets=0,disconnects=0,updates=0;
  unsigned allocations=0,notifies=0,released=0,failBuffers=0,failNotify=0;
  void (*preparePacket)()=nullptr;
  int minInterval=0,maxInterval=0,mtu=247;
  std::string payload;
  void (*afterClock)()=nullptr;
  unsigned skipClocks=0;
  unsigned failStarts=0;
  void (*duringStart)()=nullptr;
  void (*duringStop)()=nullptr;
} host;
uint32_t millis(){
  const auto now=host.now;
  if (host.afterClock) {
    if (host.skipClocks) --host.skipClocks;
    else {
      auto callback=host.afterClock;
      host.afterClock=nullptr;
      callback();
    }
  }
  return now;
}
void delay(uint32_t ms){host.now+=ms;}
#define LOGI(...) ((void)0)
#define LOGW(...) ((void)0)
namespace dlog {
struct Counters { unsigned bleConnects=0,bleRejects=0; };
Counters& counters() { static Counters c;return c; }
}

struct Queue {
  size_t limit=0,size=0;
  std::deque<std::vector<uint8_t>> items;
} queue;
using QueueHandle_t=Queue*;
constexpr int pdTRUE=1;
QueueHandle_t xQueueCreate(size_t n,size_t size){
  if (!host.queueOk) return nullptr;
  queue={n,size,{}};
  return &queue;
}
int xQueueSend(QueueHandle_t q, const void* p,int){
  assert(q);
  if (q->items.size()>=q->limit) return 0;
  auto bytes=static_cast<const uint8_t*>(p);
  q->items.emplace_back(bytes,bytes+q->size);
  return pdTRUE;
}
int xQueueReceive(QueueHandle_t q,void* p,int){
  assert(q);
  if (q->items.empty()) return 0;
  memcpy(p,q->items.front().data(),q->size);
  q->items.pop_front();
  return pdTRUE;
}
int xQueueReset(QueueHandle_t q){assert(q);q->items.clear();return pdTRUE;}
size_t uxQueueMessagesWaiting(QueueHandle_t q){assert(q);return q->items.size();}
struct ble_gap_conn_desc {
  int conn_handle=7,peer_id_addr=0;
  uint16_t conn_itvl=12,conn_latency=0,supervision_timeout=400;
  struct {bool encrypted=true,bonded=true;} sec_state;
};
int ble_gap_conn_find(int,ble_gap_conn_desc*){return host.linked?0:1;}
static void preparing(){
  if (host.preparePacket) {
    auto callback=host.preparePacket;
    host.preparePacket=nullptr;
    callback();
  }
}
struct os_mbuf {bool used=false;};
os_mbuf* ble_hs_mbuf_from_flat(const uint8_t*,size_t){
  static os_mbuf buf;
  assert(!buf.used);
  ++host.allocations;
  preparing();
  if (host.failBuffers) {--host.failBuffers;return nullptr;}
  buf.used=true;
  return &buf;
}
void os_mbuf_free_chain(os_mbuf* buf){
  assert(buf && buf->used);
  buf->used=false;
  ++host.released;
}
int ble_gatts_notify_custom(int,int,os_mbuf* buf){
  ++host.notifies;
  os_mbuf_free_chain(buf); // NimBLE takes ownership even on error.
  if (host.failNotify) {--host.failNotify;return 1;}
  ++host.packets;
  return 0;
}
constexpr int BLE_HS_ADV_F_DISC_GEN=1,BLE_HS_ADV_F_BREDR_UNSUP=2;
constexpr int ESP_PWR_LVL_P3=3,BLE_HS_IO_NO_INPUT_OUTPUT=0;
namespace NIMBLE_PROPERTY {constexpr int READ=1,READ_ENC=2,NOTIFY=4,WRITE=8,WRITE_ENC=16;}
struct NimBLEAddress { explicit NimBLEAddress(int){} };
struct NimBLEUUID { explicit NimBLEUUID(const char*){} };
struct NimBLEAdvertisementData {
  std::string content;
  void setFlags(int){}
  void setManufacturerData(const std::string& payload){content=payload;}
  void setCompleteServices(NimBLEUUID){}
  void setName(const char*){}
};
struct NimBLEAdvertising {
  void setAdvertisementData(const NimBLEAdvertisementData& data){
    host.payload=data.content;
    ++host.updates;
  }
  void setScanResponseData(const NimBLEAdvertisementData&){}
  bool isAdvertising(){return host.active;}
  void setMinInterval(int i){host.minInterval=i;}
  void setMaxInterval(int i){host.maxInterval=i;}
  bool stop(){
    ++host.stops;
    host.active=false;
    if (host.duringStop) {
      auto callback=host.duringStop;
      host.duringStop=nullptr;
      callback();
    }
    return true;
  }
  bool start(unsigned duration){
    ++host.starts;
    assert(!duration);
    if (host.failStarts) {
      --host.failStarts;
      return false;
    }
    host.active=true;
    if (host.duringStart) {
      auto callback=host.duringStart;
      host.duringStart=nullptr;
      callback();
    }
    return true;
  }
};
struct NimBLEServer;
struct NimBLECharacteristic;
struct NimBLEServerCallbacks {
  virtual void onConnect(NimBLEServer*,ble_gap_conn_desc*)=0;
  virtual void onDisconnect(NimBLEServer*,ble_gap_conn_desc*)=0;
  virtual void onAuthenticationComplete(ble_gap_conn_desc*)=0;
};
struct NimBLECharacteristicCallbacks {
  virtual void onWrite(NimBLECharacteristic*)=0;
};
using NimBLEAttValue=std::string;
struct NimBLECharacteristic {
  NimBLECharacteristicCallbacks* callback=nullptr;
  NimBLEAttValue value;
  void setCallbacks(NimBLECharacteristicCallbacks* c){callback=c;}
  void setValue(const uint8_t* v,size_t n){
    value.assign(reinterpret_cast<const char*>(v),n);
    preparing();
  }
  NimBLEAttValue getValue(){return value;}
  void notify(){++host.packets;}
  unsigned getHandle(){return 11;}
};
struct NimBLEService {
  NimBLECharacteristic status,command,event;
  NimBLECharacteristic* createCharacteristic(const char* uuid,int){
    return !strcmp(uuid,proto::CHAR_STATUS_UUID)?&status:
        !strcmp(uuid,proto::CHAR_COMMAND_UUID)?&command:&event;
  }
  void start(){}
};
struct NimBLEServer {
  NimBLEServerCallbacks* callback=nullptr;
  NimBLEService service;
  void advertiseOnDisconnect(bool){}
  void setCallbacks(NimBLEServerCallbacks* c){callback=c;}
  NimBLEService* createService(const char*){return &service;}
  int getConnectedCount(){return host.linked;}
  uint16_t getPeerMTU(int){return host.mtu;}
  void updateConnParams(int,int,int,int,int){}
  bool disconnect(int){++host.disconnects;return true;}
};
namespace NimBLEDevice {
NimBLEServer server;
NimBLEAdvertising advertising;
void init(const char*){}
void setPower(int){}
void setMTU(int){}
void setSecurityAuth(bool,bool,bool){}
void setSecurityIOCap(int){}
void startSecurity(int){}
int getNumBonds(){return 1;}
void deleteBond(NimBLEAddress){}
NimBLEServer* createServer(){return &server;}
NimBLEAdvertising* getAdvertising(){return &advertising;}
}
constexpr uint16_t BLE_HS_CONN_HANDLE_NONE=0xffff;
uint16_t ble_hs_atomic_first_conn_handle(){
  return host.linked || host.pending ? 7 : BLE_HS_CONN_HANDLE_NONE;
}
#include "radio.inc"
