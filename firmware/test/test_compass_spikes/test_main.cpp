#include <unity.h>
#include <initializer_list>
#include <cmath>
#include "qmc5883p.h"

void setUp() {}
void tearDown() {}
namespace {
void rotate(float a[3],unsigned axis,float angle) {
  const unsigned u=(axis+1)%3,v=(axis+2)%3;
  const float x=a[u],y=a[v];
  a[u]=x*cosf(angle)-y*sinf(angle);
  a[v]=x*sinf(angle)+y*cosf(angle);
}

void brief_spike_during_three_smooth_turns_cannot_reverse_north() {
  const float north[3]={3000,0,6000},flat[3]={0,0,1};
  const compass::Calibration none{};
  qmc::Session session;
  for (int bad=0;bad<3;++bad) for (int sign:{-1,1}) for (unsigned count=0;count<=4;++count) {
    session.begin(qmc::Mode::Calibration,0);
    for (unsigned i=0;i<500;++i) {
      float m[3]={3000,0,6000},g[3]={0,0,1};
      if (i<480) {
        const auto axis=i/160;
        const float turn=2*M_PI*(i%160)/160;
        for (auto vec:{m,g}) {
          rotate(vec,1,-atan2f(3000,6000));
          rotate(vec,axis,turn);
        }
      }
      if (i>=250 && i<250+count) m[bad]=sign*21000;
      session.add(40*(i+1),m,g,none,0,false);
    }
    compass::Calibration result;
    TEST_ASSERT_TRUE(session.candidate(20000,result)==qmc::Check::Ready);
    const auto heading=compass::heading(result,north,flat,0);
    TEST_ASSERT_TRUE(isfinite(heading));
    TEST_ASSERT_FLOAT_WITHIN(1,0,remainderf(heading,360));
  }
}

void flat_turn_and_four_glitches_do_not_invent_vertical_sweep() {
  const float g[]={0,0,1};
  compass::Recorder r;
  compass::Calibration c;
  for (int n=0;n<500;++n) {
    float a=2*M_PI*n/500;
    float m[]={6700*cosf(a),6700*sinf(a),n<4 ? 17000.0f : 4000.0f};
    r.add(m);
  }
  TEST_ASSERT_FALSE(r.finish(g,c));
  TEST_ASSERT_EQUAL(0,c.magic);
}

void sparse_but_consistent_edges_keep_the_original_centre() {
  const float g[]={0,0,1};
  compass::Recorder r;
  for (int n=0;n<100;++n) {
    float x=6000*cosf(2*M_PI*n/100);
    float m[]={x,x,x};
    if (n==0) m[0]=6600;
    r.add(m);
  }
  compass::Calibration c;
  TEST_ASSERT_TRUE(r.finish(g,c));
  TEST_ASSERT_FLOAT_WITHIN(.01f,300,c.offset[0]);
  TEST_ASSERT_FLOAT_WITHIN(.01f,0,c.offset[1]);
}
}
int main() {
  UNITY_BEGIN();
  RUN_TEST(brief_spike_during_three_smooth_turns_cannot_reverse_north);
  RUN_TEST(flat_turn_and_four_glitches_do_not_invent_vertical_sweep);
  RUN_TEST(sparse_but_consistent_edges_keep_the_original_centre);
  return UNITY_END();
}
