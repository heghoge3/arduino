#include "radio.h"

#include "dlog.h"

#include <atomic>
#include <Arduino.h>
#include <NimBLEDevice.h>
#include <nimble/nimble/host/src/ble_hs_atomic_priv.h>
#include <freertos/queue.h>

#include "config.h"

namespace radio {

namespace {

struct CmdItem {
  uint32_t epoch;
  uint8_t len;
  uint8_t data[247];
};

bool g_init = false;
std::atomic<State> g_state{State::OFF};
uint32_t g_idleSince = 0;
bool g_live = false;
bool g_statusOnly = false;
bool g_powerPackets = false;
bool g_altitudePackets = false;
bool g_secured = false;
bool g_pairing = false;
volatile uint16_t g_conn = 0xFFFF;
int g_bondsAtConnect = 0;
uint32_t g_advUntilMs = 0;
uint32_t g_advRetryAt = 0;
uint8_t g_advFailures = 0;
std::atomic<uint32_t> g_lastRxMs{0};
uint32_t g_windowUntilMs = 0;
uint32_t g_pairUntilMs = 0;
volatile bool g_disconnected = false;
volatile uint32_t g_clientEpoch=0;
volatile bool g_dropSecured = false;  // оборвалась связь с сопряжённым телефоном
uint32_t g_selfEpoch = 0;
bool g_selfDisconnect = false;        // рвём сами (BYE, тайм-аут) — окно потом не нужно

NimBLEServer* g_server = nullptr;
NimBLECharacteristic* g_status = nullptr;
NimBLECharacteristic* g_event = nullptr;
QueueHandle_t g_queue = nullptr;
proto::Beacon g_lastBeacon{};

// Интервалы в единицах BLE
uint16_t advUnits(uint16_t ms) { return ms * 1000 / 625; }

class ServerCB : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* s, ble_gap_conn_desc* desc) override {
    // A delayed main loop must not extend manual pairing into a later
    // reconnect-only window. Preserve a handshake that started in time.
    if (g_pairing && int32_t(millis()-g_pairUntilMs)>=0) g_pairing=false;
    g_conn = desc->conn_handle;
    g_clientEpoch++;
    // Commands left by the previous client are already invalid by epoch.
    // Free their slots before accepting writes for this connection.
    if (g_queue && uxQueueMessagesWaiting(g_queue)) xQueueReset(g_queue);
    g_lastRxMs = millis();
    g_state = State::CONNECTED;
    g_live = false;
    g_statusOnly = false;
    g_powerPackets = false;
    g_altitudePackets = false;
    g_secured = desc->sec_state.encrypted && desc->sec_state.bonded;
    g_bondsAtConnect = NimBLEDevice::getNumBonds();
    dlog::counters().bleConnects++;
    LOGI(M_BLE, "телефон подключился, шифрование %d, сопряжён %d", desc->sec_state.encrypted, desc->sec_state.bonded);
    // Сразу просим шифрование: сопряжённый телефон восстановит его без вопросов
    NimBLEDevice::startSecurity(desc->conn_handle);
  }

  void onDisconnect(NimBLEServer*, ble_gap_conn_desc*) override {
    LOGI(M_BLE, "телефон отключился");
    g_clientEpoch++;
    g_conn = 0xFFFF;
    g_live = false;
    g_statusOnly = false;
    g_powerPackets = false;
    g_altitudePackets = false;
    g_dropSecured = g_secured;
    g_secured = false;
    g_disconnected = true;
  }

  void onAuthenticationComplete(ble_gap_conn_desc* desc) override {
    bool newBond = NimBLEDevice::getNumBonds() > g_bondsAtConnect;
    if (!desc->sec_state.encrypted || (newBond && !g_pairing)) {
      // Чужой телефон: сопряжение только в окне после долгого нажатия B (ТЗ, раздел 11)
      dlog::counters().bleRejects++;
      LOGW(M_BLE, "отказ: %s", !desc->sec_state.encrypted ? "шифрование не удалось" : "чужой телефон вне окна сопряжения");
      if (newBond) NimBLEDevice::deleteBond(NimBLEAddress(desc->peer_id_addr));
      g_server->disconnect(desc->conn_handle);
      return;
    }
    g_secured = desc->sec_state.bonded;
    if (newBond) LOGI(M_BLE, "новый телефон сопряжён");
  }
};

class CommandCB : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c) override {
    NimBLEAttValue v = c->getValue();
    CmdItem item;item.epoch=g_clientEpoch;
    item.len = v.length() > sizeof(item.data) ? sizeof(item.data) : v.length();
    memcpy(item.data, v.data(), item.len);
    g_lastRxMs = millis();
    // Разбор и выполнение — в основном цикле, не в потоке BLE
    xQueueSend(g_queue, &item, 0);
  }
};

void buildAdv(const proto::Beacon& b) {
  uint8_t payload[2 + proto::BEACON_SIZE];
  payload[0] = proto::COMPANY_ID & 0xFF;
  payload[1] = proto::COMPANY_ID >> 8;
  proto::encodeBeacon(b, payload + 2, proto::BEACON_SIZE);

  NimBLEAdvertisementData ad;
  ad.setFlags(BLE_HS_ADV_F_DISC_GEN | BLE_HS_ADV_F_BREDR_UNSUP);
  ad.setManufacturerData(std::string(reinterpret_cast<char*>(payload), sizeof(payload)));
  NimBLEAdvertisementData sr;
  sr.setCompleteServices(NimBLEUUID(proto::SERVICE_UUID));
  sr.setName("vabuGEOde");
  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  adv->setAdvertisementData(ad);
  adv->setScanResponseData(sr);
}

bool ensureInit() {
  if (g_init) return true;
  if (!g_queue) g_queue = xQueueCreate(8, sizeof(CmdItem));
  if (!g_queue) {
    LOGW(M_BLE, "Нет памяти для очереди BLE");
    return false;
  }
  NimBLEDevice::init("vabuGEOde");
  NimBLEDevice::setPower(ESP_PWR_LVL_P3);
  NimBLEDevice::setMTU(247);
  // Сопряжение «без ввода кода», с запоминанием (bonding) и Secure Connections
  NimBLEDevice::setSecurityAuth(true, false, true);
  NimBLEDevice::setSecurityIOCap(BLE_HS_IO_NO_INPUT_OUTPUT);

  g_server = NimBLEDevice::createServer();
  g_server->setCallbacks(new ServerCB());
  g_server->advertiseOnDisconnect(false);
  NimBLEService* svc = g_server->createService(proto::SERVICE_UUID);
  g_status = svc->createCharacteristic(proto::CHAR_STATUS_UUID,
                                       NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::READ_ENC | NIMBLE_PROPERTY::NOTIFY);
  // Запись только по зашифрованной связи: телефон без сопряжения командовать не сможет
  NimBLECharacteristic* cmd = svc->createCharacteristic(proto::CHAR_COMMAND_UUID,
                                                        NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_ENC);
  cmd->setCallbacks(new CommandCB());
  g_event = svc->createCharacteristic(proto::CHAR_EVENT_UUID, NIMBLE_PROPERTY::NOTIFY);
  svc->start();
  g_init = true;
  return true;
}

// NimBLE-Arduino 1.4.x inserts the connection before dispatching onConnect.
// Read the host list under its lock, never the server callback's std::vector.
bool linkAccepted() {
  return ble_hs_atomic_first_conn_handle()!=BLE_HS_CONN_HANDLE_NONE;
}

bool reserveAdv(State target) {
  State current=g_state.load();
  if (current==State::CONNECTED || (target==State::BEACON && current==State::WINDOW)) return false;
  // A fast onConnect() must win even if it runs inside the stack's start().
  if (!ensureInit() || (g_conn==0xffff && linkAccepted())) return false;
  if (!g_state.compare_exchange_strong(current,target)) return false;
  g_advFailures=0;
  return true;
}

void startAdv(State target) {
  const bool window=target==State::WINDOW;
  const uint16_t intervalMs=window ? WINDOW_ADV_INTERVAL_MS : BEACON_ADV_INTERVAL_MS;
  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  if (adv->isAdvertising()) adv->stop();
  if (g_state!=target) return;
  buildAdv(g_lastBeacon);
  adv->setMinInterval(advUnits(intervalMs));
  adv->setMaxInterval(advUnits(intervalMs + 10));
  if (g_state!=target) return;
  if (adv->start(0) || adv->isAdvertising()) {
    g_advFailures=0;
    return;
  }
  // A busy or unsynced host gets two nonblocking retries. Never restart
  // the original beacon, connection or pairing deadline.
  constexpr uint16_t retryMs[2][2]={{50,100},{250,750}}; // beacon, window
  if (++g_advFailures<3) {
    g_advRetryAt=millis()+retryMs[window][g_advFailures-1];
  } else if (g_state.compare_exchange_strong(target,State::OFF)) {
    g_idleSince=millis();
    g_pairing=false;
    LOGW(M_BLE,"Не удалось запустить вещание BLE");
  }
}

bool stopAdv() {
  if (!g_init) return true;
  auto* adv=NimBLEDevice::getAdvertising();
  return !adv->isAdvertising() || adv->stop();
}

// stop() can yield to the BLE task. Close only the advertising state we
// saw on entry, never a CONNECTED published between the check and store.
bool finishAdv(State expected, uint32_t now) {
  if ((expected!=State::BEACON && expected!=State::WINDOW) ||
      !stopAdv() || !g_state.compare_exchange_strong(expected,State::OFF)) return false;
  g_idleSince=now;
  return true;
}

}  // namespace

State state() { return g_state; }
bool started() { return g_init; }
bool idleForSleep() {
  return !g_init || (g_state==State::OFF && !g_disconnected && g_conn==0xffff &&
      !g_secured && (!g_queue || !uxQueueMessagesWaiting(g_queue)) &&
      !NimBLEDevice::getAdvertising()->isAdvertising() && !linkAccepted() &&
      g_state==State::OFF);
}
bool settledForSleep(uint32_t now) {
  // The extra quiet interval applies only to radio parking and manual tests.
  return !g_init || (now-g_idleSince>=350 && idleForSleep());
}
uint32_t clientEpoch() { return g_clientEpoch; }
bool connected() { return g_state == State::CONNECTED; }
bool live() { return connected() && g_live; }
bool wantsStatus() { return connected() && (g_live || g_statusOnly); }
bool secured() { return connected() && g_secured; }
bool windowOpen() {
  return g_state==State::WINDOW && !g_advFailures && NimBLEDevice::getAdvertising()->isAdvertising();
}
bool pairingOpen() {
  return windowOpen() && g_pairing && int32_t(millis()-g_pairUntilMs)<0;
}

void beacon(const proto::Beacon& b) {
  if (!reserveAdv(State::BEACON)) return;
  g_lastBeacon = b;
  startAdv(State::BEACON);
  g_advUntilMs = millis() + BEACON_BURST_MS;
}

void openWindow(const proto::Beacon& b, bool pairing) {
  if (g_state == State::CONNECTED) return;
  if (!pairing && g_state==State::WINDOW && g_pairing && int32_t(millis()-g_pairUntilMs)<0) {
    // Alerts refresh discoverability for our phone, but must neither end
    // nor renew the user's original two-minute pairing permission.
    g_windowUntilMs = millis() + WINDOW_MS;
    updateBeacon(b);
    return;
  }
  if (!reserveAdv(State::WINDOW)) return;
  g_lastBeacon = b;
  g_lastBeacon.flags |= proto::B_WINDOW;
  g_windowUntilMs = millis() + WINDOW_MS;
  g_pairUntilMs = g_windowUntilMs;
  g_pairing = pairing;
  startAdv(State::WINDOW);
}

void updateBeacon(const proto::Beacon& b) {
  if (g_state != State::BEACON && g_state != State::WINDOW) return;
  g_lastBeacon = b;
  if (g_state == State::WINDOW) g_lastBeacon.flags |= proto::B_WINDOW;
  if (g_advFailures) return;
  if (NimBLEDevice::getAdvertising()->isAdvertising()) {
    buildAdv(g_lastBeacon);
  } else if (g_state==State::WINDOW && int32_t(millis()-g_windowUntilMs)<0 &&
             g_conn==0xffff && !linkAccepted()) {
    // Resume only the remaining time. A new connection can already be
    // listed by the stack while its onConnect callback is still pending.
    startAdv(State::WINDOW);
  }
}

void poll() {
  uint32_t now = millis();
  if (g_disconnected) {
    g_disconnected = false;
    const uint32_t epoch=g_clientEpoch;
    const bool reopen=g_dropSecured && !(g_selfDisconnect && epoch==g_selfEpoch+1u);
    g_dropSecured = false;
    if (epoch!=g_selfEpoch) g_selfDisconnect = false;
    g_idleSince = now;
    // USB can keep the CPU alive during OFF → ON. A late disconnect must
    // not orphan a newer advertising window or overwrite a new client.
    if (g_state==State::CONNECTED && g_conn==0xffff) {
      g_state = State::OFF;
      g_pairing = false;
      if (reopen) {
        LOGI(M_BLE, "связь оборвалась — окно переподключения");
        openWindow(g_lastBeacon, false);
      }
    }
  }
  switch (g_state) {
    case State::BEACON:
      if ((int32_t)(now - g_advUntilMs) >= 0) {
        finishAdv(State::BEACON,now);
      } else if (g_advFailures && int32_t(now-g_advRetryAt)>=0) startAdv(State::BEACON);
      break;
    case State::WINDOW:
      if (g_pairing && int32_t(now-g_pairUntilMs)>=0) g_pairing=false;
      if ((int32_t)(now - g_windowUntilMs) >= 0) {
        if (finishAdv(State::WINDOW,now)) g_pairing=false;
      } else if (g_advFailures && int32_t(now-g_advRetryAt)>=0) startAdv(State::WINDOW);
      break;
    case State::CONNECTED: {
      // A packet can arrive on the BLE task between poll's clock read and
      // the timeout check. Read time after RX and never overwrite a new RX.
      const uint32_t epoch=g_clientEpoch;
      uint32_t last=g_lastRxMs.load();
      const uint32_t checked=millis();
      if (checked-last>SESSION_TIMEOUT_MS && epoch==g_clientEpoch &&
          g_lastRxMs.compare_exchange_strong(last,checked)) {
        disconnect();
        LOGW(M_BLE, "телефон молчит %lu с — рву связь", (unsigned long)((checked-last) / 1000));
      }
      break;
    }
    case State::OFF: {
      // NimBLE may resume start(0) on host resync even after stop().
      // isAdvertising() reads the host's local flag, without a radio command.
      static uint32_t lastCheck=0;
      if (g_init && g_conn==0xffff && now-lastCheck>=1000) {
        lastCheck=now;
        if (NimBLEDevice::getAdvertising()->isAdvertising() && stopAdv()) g_idleSince=now;
      }
      break;
    }
  }
}

bool popCommand(uint8_t* buf, size_t& len) {
  if (!g_queue) return false;
  CmdItem item;
  do{if (xQueueReceive(g_queue, &item, 0) != pdTRUE) return false;}while(item.epoch!=g_clientEpoch);
  memcpy(buf, item.data, item.len);
  len = item.len;
  return true;
}

void setLive(bool on, bool altitude, bool statusOnly, bool power) {
  const uint32_t epoch = g_clientEpoch;
  const uint16_t handle = g_conn;
  const bool changed = (g_live || g_statusOnly) != (on || statusOnly);
  g_powerPackets = power;
  g_live = on;
  g_statusOnly = statusOnly;
  g_altitudePackets = altitude;
  if (!connected() || handle == 0xFFFF) return;
  // SESSION is also a keepalive. Check the actual negotiated parameters,
  // so an ignored request or a subsequent phone change can still be retried.
  // Never suppress a mode switch while a previous update may be in flight.
  const auto timing = connectionTiming(on, statusOnly);
  ble_gap_conn_desc current{};
  if (!changed && ble_gap_conn_find(handle, &current) == 0 &&
      timing.matches(current.conn_itvl, current.conn_latency, current.supervision_timeout)) return;
  if (epoch != g_clientEpoch || handle != g_conn || !connected()) return;
  g_server->updateConnParams(handle, timing.shortest, timing.longest, timing.latency, timing.timeout);
}

bool canSendOptions() {
  const uint16_t handle = g_conn;
  return secured() && g_server && handle!=0xffff &&
         g_server->getPeerMTU(handle)>=proto::INFO_OPTIONS_MAX+3 &&
         g_conn==handle && secured();
}

bool powerPackets() {
  return connected() && g_powerPackets && g_conn != 0xFFFF &&
         g_server->getPeerMTU(g_conn) >= proto::STATUS_POWER_SIZE + 3;
}
bool altitudePackets() { return connected() && g_altitudePackets; }

void touch() { g_lastRxMs = millis(); }

void disconnect() {
  if (!connected() || g_conn == 0xFFFF) return;
  g_selfEpoch = g_clientEpoch;
  g_selfDisconnect = true;
  g_server->disconnect(g_conn);
}

bool pauseAdvertising() {
  if (connected() || g_pairing || g_disconnected || g_conn!=0xffff) return false;
  if (!g_init) return true;
  const auto current=g_state.load();
  if (current!=State::OFF && (linkAccepted() || !finishAdv(current,millis()))) return false;
  return idleForSleep();
}

void shutdown() {
  if (!g_init) return;
  stopAdv();
  // Вызывается только перед deep sleep. Не удаляем стек и его объекты, пока
  // FreeRTOS может выполнять отложенные BLE-таймеры после отключения телефона.
  // Сам deep sleep выключает радио; после пробуждения setup запускается заново.
  g_state = State::OFF;
  g_live = g_statusOnly = g_powerPackets = g_altitudePackets = g_secured = g_pairing = false;
}

size_t satelliteCapacity() {
  const uint32_t epoch=g_clientEpoch;
  const uint16_t handle=g_conn;
  if (!secured() || handle==0xffff) return 0;
  const uint16_t mtu=g_server->getPeerMTU(handle);
  // Three ATT header bytes, three SATS header bytes, four per satellite.
  if (mtu<10 || epoch!=g_clientEpoch || !secured()) return 0;
  const size_t count=(mtu-6)/4;
  return count<proto::MAX_SATS ? count : proto::MAX_SATS;
}

bool sendStatus(const uint8_t* data, size_t len) {
  const uint32_t epoch=g_clientEpoch;
  if (!secured() || !g_status) return false;
  g_status->setValue(data, len);
  if (epoch!=g_clientEpoch || !secured()) return false;
  g_status->notify();
  return true;
}

bool sendEvent(const uint8_t* data, size_t len) {
  const uint32_t epoch = g_clientEpoch;
  const uint16_t conn = g_conn;
  if (!secured() || !g_event || conn == 0xFFFF) return false;
  // Уведомление напрямую через стек, чтобы знать, ушло ли оно: при выгрузке пачкой буферы NimBLE
  // кончаются, и notify() молча теряет пакеты. Несколько коротких попыток, потом — false
  for (int attempt = 0; attempt < 5; attempt++) {
    if (g_clientEpoch != epoch || !secured()) return false;
    os_mbuf* om = ble_hs_mbuf_from_flat(data, len);
    // Preparing a packet may yield to a reconnect reusing the same handle.
    // The buffer belongs to us until the stack takes it in notify_custom.
    if (epoch!=g_clientEpoch || conn!=g_conn || !secured()) {
      if (om) os_mbuf_free_chain(om);
      return false;
    }
    if (om && ble_gatts_notify_custom(conn, g_event->getHandle(), om) == 0) return true;
    // om при ошибке стек освобождает сам
    delay(10);
  }
  return false;
}

}  // namespace radio
