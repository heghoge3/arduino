#pragma once
#include <Preferences.h>
#include <nvs.h>

// A missing optional setting is routine, especially on a new hike. The
// Arduino 2.0.17 getBytesLength path logs an error for each missing key.
// Reuse its already-open handle, keep all writes on Preferences, and
// leave lifecycle recovery and mandatory reads on their stricter paths.
class BootPreferences final : public Preferences {
 public:
  class Optional {
   public:
    explicit Optional(const BootPreferences& source) : store(source) {}
    size_t getBytes(const char* key, void* destination, size_t expected) const {
      if (!store._started || !destination || !expected) return 0;
      size_t actual=expected;
      const auto status=nvs_get_blob(store._handle,key,destination,&actual);
      if (status==ESP_ERR_NVS_NOT_FOUND) return 0;
      if (status!=ESP_OK || actual!=expected) {
        // Lead with the status and a known setting name. Do not log any values.
        log_e("NVS %04X %s len=%u/%u",unsigned(status),key,unsigned(actual),unsigned(expected));
        return 0;
      }
      return actual;
    }
   private:
    const BootPreferences& store;
  };
  Optional optionalBlobs() const { return Optional(*this); }
};
