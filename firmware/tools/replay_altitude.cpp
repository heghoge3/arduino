#include "altitude_filter.h"
#include "spoof.h"

#include <cstdlib>
#include <ctime>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <sstream>
#include <string>
#include <unordered_map>
#include <vector>

namespace {

std::vector<std::string> columns(const std::string& line) {
  std::vector<std::string> fields;
  std::size_t start = 0;
  for (;;) {
    const auto end = line.find(',', start);
    fields.push_back(line.substr(start, end == std::string::npos ? end : end - start));
    if (end == std::string::npos) return fields;
    start = end + 1;
  }
}

bool readLine(std::istream& input, std::string& line) {
  if (!std::getline(input, line)) return false;
  if (!line.empty() && line.back() == '\r') line.pop_back();
  return true;
}

bool timestamp(const std::string& text, uint32_t& value) {
  std::tm date{};
  std::istringstream input(text);
  if (!(input >> std::get_time(&date, "%Y-%m-%dT%H:%M:%SZ")) || input.peek() != EOF) return false;
  const auto seconds = timegm(&date);
  char canonical[32]{};
  std::strftime(canonical, sizeof(canonical), "%Y-%m-%dT%H:%M:%SZ", &date);
  if (seconds < 0 || static_cast<uint64_t>(seconds) > UINT32_MAX || text != canonical) return false;
  value = static_cast<uint32_t>(seconds);
  return true;
}

double number(const std::string& text) {
  const char* start = text.c_str();
  char* end = nullptr;
  const double parsed = std::strtod(start, &end);
  return end != start && *end == '\0' && std::isfinite(parsed) ? parsed : NAN;
}

void outputNumber(double value) {
  if (std::isfinite(value)) std::cout << value;
  std::cout << ',';
}

}  // namespace

int main(int argc, char** argv) {
  if (argc != 2) {
    std::cerr << "usage: altitude-replay track.csv\n";
    return 2;
  }
  std::ifstream input(argv[1]);
  std::string line;
  if (!readLine(input, line)) {
    std::cerr << "Cannot read CSV header\n";
    return 2;
  }
  const auto header = columns(line);
  std::unordered_map<std::string, std::size_t> indexes;
  for (std::size_t i = 0; i < header.size(); ++i) indexes.emplace(header[i], i);
  if (indexes.count("ts_utc") == 0 || indexes.count("press") == 0 || indexes.size() != header.size()) {
    std::cerr << "Expected unique columns including ts_utc and press\n";
    return 2;
  }

  std::cout << line << ",replay_barometric_m,replay_relative_m,replay_correction_m,replay_stationary,replay_gps_correction\n"
            << std::fixed << std::setprecision(3);
  altitude::Filter filter;
  double previousSteps = NAN;
  uint32_t previousTime = 0;
  unsigned row = 1;
  while (readLine(input, line)) {
    ++row;
    if (line.empty()) continue;
    const auto fields = columns(line);
    const std::string empty;
    const auto field = [&](const char* name) -> const std::string& {
      const auto it = indexes.find(name);
      return it == indexes.end() ? empty : fields[it->second];
    };
    altitude::Sample sample;
    if (fields.size() != header.size() || !timestamp(field("ts_utc"), sample.timeS) ||
        sample.timeS < previousTime) {
      std::cerr << "Invalid or out-of-order CSV row " << row << '\n';
      return 2;
    }
    previousTime = sample.timeS;

    sample.pressureHpa = number(field("press"));
    const double reason = number(field("spoof_reason"));
    const bool recovering = reason >= 0 && reason <= 255 && (static_cast<unsigned>(reason) & spoof::R_RECOVERY);
    const bool acceptedGps = field("src") == "gps" && field("spoof") == "0" &&
                             !recovering && (field("uncertain").empty() || field("uncertain") == "0");
    const double hdop = number(field("hdop"));
    const double vdop = number(field("vdop"));
    if (indexes.count("gps_used")) {
      if (field("gps_used") == "1") {
        sample.trustedGpsMslM = number(field("alt_gps"));
        if (!std::isfinite(sample.trustedGpsMslM)) sample.trustedGpsMslM = number(field("alt_gps_raw"));
      }
    } else if (acceptedGps && field("fix_type") == "3" && number(field("sats")) >= 5 &&
               hdop > 0.0 && hdop <= 3.0 && (field("vdop").empty() || (vdop > 0.0 && vdop <= 4.0))) {
      sample.trustedGpsMslM = number(field("alt_gps"));
    }
    const double steps = number(field("steps"));
    sample.moving = indexes.count("moving") ? field("moving") == "1" :
        (steps > previousSteps) || (acceptedGps && number(field("speed")) > 1.8);
    previousSteps = steps;
    sample.mpuQuiet = field("mpu_still") == "1";

    const auto estimate = filter.update(sample);
    std::cout << line << ',';
    outputNumber(estimate.barometricM);
    outputNumber(estimate.relativeM);
    outputNumber(estimate.correctionM);
    std::cout << estimate.stationary << ',' << estimate.gpsCorrection << '\n';
  }
  return input.bad() || !std::cout ? 2 : 0;
}
