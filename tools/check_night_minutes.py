#!/usr/bin/env python3
"""Run after :app:assembleDebug with the firmware worktree as argument. No device or network."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile

# Output the LCD components as text. No GPS, display driver or serial port needed.
GENERATOR = r"""#include "coordinate_dms.h"
#include <cstdio>
#include <cstdlib>
#include <random>
void emit(double x, double y) {
  coordinate::DecimalMinutes a{}, b{};
  if (!coordinate::splitMinutes(x,true,a) || !coordinate::splitMinutes(y,false,b)) std::abort();
  printf("%.16f\t%.16f\t%c %3u°%02u.%03u' %c %3u°%02u.%03u'\n",x,y,
  a.hemisphere,a.degrees,a.minutes,a.thousandths,b.hemisphere,b.degrees,b.minutes,b.thousandths);
}
int main(){
  for(double x : {-90.,-89.999999,-0.00001,-0.,0.,0.00001,89.999999,90.})
    for(double y : {-180.,-179.999999,-0.00001,-0.,0.,0.00001,179.999999,180.}) emit(x,y);
  std::mt19937_64 r(20261228);
  std::uniform_real_distribution<double> v(-1,1);
  for(int i=0;i<10000;i++) {
    const double x=90*v(r);
    emit(x,180*v(r));
  }
}
"""

# Exercise both the pair parser and the actual seven decimal places used by the form.
CHECKER = r"""import com.vabugeode.app.ui.screens.GoalCoordinatesKt;
import java.io.*;
import java.util.*;
class MinuteCheck {
 public static void main(String[] args) throws Exception {
   Locale.setDefault(Locale.forLanguageTag("ru-RU"));
   var input = new BufferedReader(new InputStreamReader(System.in,"UTF-8"));
   String s;
   int n=0;
   double worst=0;
   while ((s=input.readLine())!=null) {
     var p=s.split("\t");
     var parsed=Objects.requireNonNull(GoalCoordinatesKt.coordinatePair(p[2]),s);
     var other=GoalCoordinatesKt.coordinatePair(p[2].replace('.',',').replace("'","′"));
     if (!parsed.equals(other)) throw new AssertionError(s);
     double lat=GoalCoordinatesKt.coordinate(GoalCoordinatesKt.goalText(parsed.getFirst()),90);
     double lon=GoalCoordinatesKt.coordinate(GoalCoordinatesKt.goalText(parsed.getSecond()),180);
     double diff=Math.max(Math.abs(lat-Double.parseDouble(p[0])),Math.abs(lon-Double.parseDouble(p[1])));
     if (!Double.isFinite(diff) || diff>0.5/60000+0.000000051) throw new AssertionError(s+" "+diff);
     worst=Math.max(worst,diff);
     n++;
   }
   if (n!=10064) throw new AssertionError(n);
   System.out.println("PASS "+n+" pairs, two separator variants, max single-axis roundtrip difference in degrees "+worst);
 }
}
"""


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("firmware_worktree", type=Path)
    cli.add_argument("--stdlib", type=Path, help="Override Gradle's cached Kotlin standard library")
    args = cli.parse_args()
    root = Path(__file__).resolve().parents[1]
    core = args.firmware_worktree.resolve() / "firmware/lib/core"
    classes = root / "android/app/build/tmp/kotlin-classes/debug"
    if not (core / "coordinate_dms.h").is_file():
        cli.error("Point to the root of the firmware worktree with F21.")
    if not (classes / "com/vabugeode/app/ui/screens/GoalCoordinatesKt.class").is_file():
        cli.error("Build Android debug with G23 first.")
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    libs = cache / "caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib"
    stdlib = args.stdlib or next(libs.glob("2.0.21/*/kotlin-stdlib-2.0.21.jar"), None)
    if not stdlib or not stdlib.is_file():
        cli.error("Pass the Kotlin standard library JAR from the debug build with --stdlib.")
    with tempfile.TemporaryDirectory() as folder:
        tmp = Path(folder)
        (tmp / "minutes.cpp").write_text(GENERATOR, encoding="utf-8")
        (tmp / "MinuteCheck.java").write_text(CHECKER, encoding="utf-8")
        cp = os.pathsep.join((str(classes), str(stdlib.resolve()), folder))
        subprocess.run(["g++", "-std=c++17", "-I", str(core), "minutes.cpp", "-o", "minutes"],
                       cwd=tmp, check=True)
        subprocess.run(["javac", "-encoding", "UTF-8", "-cp", cp, "MinuteCheck.java"], cwd=tmp, check=True)
        pairs = subprocess.check_output([str(tmp / "minutes")], cwd=tmp)
        subprocess.run(["java", "-Xmx80m", "-cp", cp, "MinuteCheck"], cwd=tmp, input=pairs, check=True)


if __name__ == "__main__":
    main()
