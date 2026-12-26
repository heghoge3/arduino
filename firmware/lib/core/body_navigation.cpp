#include "body_navigation.h"

namespace navigation {
constexpr double metresPerDegree=6371000.0*M_PI/180.0;

double Overview::east(Coordinate p) const {
  return longitudeDelta(origin_,p)*longitudeScale_;
}
double Overview::north(Coordinate p) const {
  return (double(p.lat7)-origin_.lat7)*metresPerDegree/1e7;
}

Overview::Overview(const Track& track,Coordinate origin,const Coordinate* goal,bool banner,uint8_t zoom)
    : origin_(origin),longitudeScale_(cos(origin.lat7/1e7*M_PI/180)*metresPerDegree),
      centerY_(banner ? 30 : 25),top_(banner ? 10 : 0) {
  const double height=banner ? 20 : 30;
  double left=0,right=0,top=0,bottom=0;
  for (const auto& point:track) {
    const double x=east(point.position),y=north(point.position);
    left=fmin(left,x); right=fmax(right,x);
    bottom=fmin(bottom,y); top=fmax(top,y);
  }
  const double span=fmax((right-left)/86,(top-bottom)/height);
  scale_=fmax(0.75,span);
  if (goal && goal->valid()) {
    const double x=east(*goal),y=north(*goal);
    const double withGoal=fmax((fmax(right,x)-fmin(left,x))/86,
                                (fmax(top,y)-fmin(bottom,y))/height);
    if (withGoal<=fmax(4.0,scale_*1.6)) {
      left=fmin(left,x); right=fmax(right,x);
      bottom=fmin(bottom,y); top=fmax(top,y);
      scale_=fmax(scale_,withGoal);
      includeGoal_=true;
    }
  }
  if (zoom==2 || zoom==4) {
    midX_=midY_=0;
    scale_/=zoom;
    return;
  }
  midX_=(left+right)/2;
  midY_=(bottom+top)/2;
}

Pixel Overview::pixel(Coordinate p) const {
  return {72+int(lround((east(p)-midX_)/scale_)),centerY_-int(lround((north(p)-midY_)/scale_))};
}

bool Overview::clip(Pixel& a,Pixel& b) const {
  if (visible(a) && visible(b)) return true;
  // Parametric segment intersection with the four sides of the viewport.
  const int dx=b.x-a.x,dy=b.y-a.y;
  float begin=0,end=1;
  auto edge=[&](int p,int q) {
    if (!p) return q>=0;
    const float t=float(q)/p;
    if (p<0) begin=fmaxf(begin,t);
    else end=fminf(end,t);
    return begin<=end;
  };
  if (!edge(-dx,a.x-22) || !edge(dx,127-a.x) ||
      !edge(-dy,a.y-top_) || !edge(dy,49-a.y)) return false;
  b={a.x+int(lroundf(end*dx)),a.y+int(lroundf(end*dy))};
  a={a.x+int(lroundf(begin*dx)),a.y+int(lroundf(begin*dy))};
  return true;
}
} // namespace navigation
