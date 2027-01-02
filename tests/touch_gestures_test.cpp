// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression tests for the public SDL touch recognizer contract.
#include "../platform/sdl/touch.hpp"
#include <cstdio>
#include <vector>

namespace {
struct E { int kind, button; float x, y, a, b; };
std::vector<E> events;
void move(float x,float y){events.push_back({0,0,x,y,0,0});}
void button(int b,bool d,float x,float y){events.push_back({d?1:2,b,x,y,0,0});}
void pan(float x,float y,float px,float py){events.push_back({3,0,px,py,x,y});}
void wheel(int n,float x,float y){events.push_back({4,n,x,y,0,0});}
void zoom(float s,float x,float y){events.push_back({5,0,x,y,s,0});}
int team(float,float){return 0;}
bool snap(float*,float*){return false;}
touch::Output out{move,button,pan,wheel,zoom,team,snap};
int failures=0;
#define CHECK(x) do { if(!(x)){std::fprintf(stderr,"FAIL %s:%d %s\n",__FILE__,__LINE__,#x);++failures;} } while(0)
int count(int k,int b=-1){int n=0;for(auto&e:events)if(e.kind==k&&(b<0||e.button==b))++n;return n;}
void clear(){events.clear();touch::set_screen(800,600,650);touch::set_pinch(false);touch::set_two_finger_tap(true);touch::set_hold_ms(450);touch::set_slop(10);touch::set_pan_speed(100);}
void tap(){clear();touch::finger_down(1,100,100,0,out);touch::finger_up(1,100,100,50,out);touch::tick(200,out);CHECK(count(1,0)==1);CHECK(count(2,0)==1);}
void hold(){clear();touch::finger_down(1,100,100,0,out);touch::tick(500,out);touch::finger_up(1,100,100,520,out);CHECK(count(1,1)==1);}
void one_finger_pan(){clear();touch::finger_down(1,300,300,0,out);touch::finger_move(1,360,320,50,out);touch::finger_up(1,360,320,80,out);CHECK(count(3)>0);}
void two_finger_pan(){clear();touch::finger_down(1,300,300,0,out);touch::finger_down(2,400,300,10,out);touch::finger_move(1,350,300,30,out);touch::finger_move(2,450,300,40,out);touch::finger_move(1,400,300,50,out);touch::finger_move(2,500,300,60,out);touch::finger_up(1,400,300,70,out);touch::finger_up(2,500,300,80,out);CHECK(count(3)>0);}
void pinch(){clear();touch::set_pinch(true);touch::set_window_point(300,300);touch::finger_down(1,300,300,0,out);touch::set_window_point(500,300);touch::finger_down(2,500,300,10,out);touch::set_window_point(250,300);touch::finger_move(1,250,300,30,out);touch::set_window_point(550,300);touch::finger_move(2,550,300,40,out);CHECK(count(5)>0);touch::finger_up(1,250,300,50,out);touch::finger_up(2,550,300,60,out);}
void lost_finger(){clear();touch::finger_down(7,100,100,0,out);uint64_t ids[4]{};CHECK(touch::finger_list(ids,4)==1&&ids[0]==7);touch::forget_finger(7,100,out);CHECK(!touch::active());CHECK(touch::finger_list(ids,4)==0);}
void sidebar_scroll(){clear();touch::finger_down(1,700,300,0,out);touch::finger_move(1,700,360,50,out);touch::finger_up(1,700,360,80,out);CHECK(count(4)>0);CHECK(count(3)==0);}
void fast_tap_commands(){clear();touch::set_two_finger_tap(false);touch::finger_down(1,300,300,0,out);touch::finger_up(1,300,300,40,out);CHECK(count(1,0)==1);CHECK(count(2,0)==1);touch::tick(200,out);CHECK(count(1,0)==1);}
void two_finger_tap_can_be_disabled(){clear();touch::set_two_finger_tap(false);touch::finger_down(1,300,300,0,out);touch::finger_down(2,350,300,20,out);touch::finger_up(1,300,300,50,out);touch::finger_up(2,350,300,60,out);CHECK(count(1,1)==0);}
void configured_sensitivity(){clear();touch::set_slop(16);touch::finger_down(1,300,300,0,out);touch::finger_move(1,312,300,50,out);touch::finger_up(1,312,300,80,out);touch::tick(200,out);CHECK(count(3)==0);CHECK(count(1,0)==1);}
void configured_camera_speed(){clear();touch::set_pan_speed(150);touch::finger_down(1,300,300,0,out);touch::finger_move(1,330,320,50,out);CHECK(count(3)>0);CHECK(events.back().a==-45.0f&&events.back().b==-30.0f);touch::finger_up(1,330,320,80,out);}
void unsupported_settings_are_masked(){clear();touch::set_slop(99);touch::set_pan_speed(125);touch::finger_down(1,300,300,0,out);touch::finger_move(1,312,300,50,out);CHECK(count(3)>0);CHECK(events.back().a==-12.0f);touch::finger_up(1,312,300,80,out);}
void tap_and_drag_box_select(){clear();touch::finger_down(1,200,200,0,out);touch::finger_up(1,200,200,40,out);touch::finger_down(2,205,205,120,out);touch::finger_move(2,320,300,180,out);touch::finger_up(2,320,300,240,out);CHECK(count(3)==0);CHECK(count(1,0)==1);CHECK(count(2,0)==1);}
void double_tap_still_clicks_twice(){clear();touch::finger_down(1,200,200,0,out);touch::finger_up(1,200,200,40,out);touch::finger_down(2,202,202,110,out);touch::finger_up(2,202,202,150,out);CHECK(count(3)==0);CHECK(count(1,0)==2);CHECK(count(2,0)==2);}
}
int main(){tap();hold();one_finger_pan();two_finger_pan();pinch();lost_finger();sidebar_scroll();fast_tap_commands();two_finger_tap_can_be_disabled();configured_sensitivity();configured_camera_speed();unsupported_settings_are_masked();tap_and_drag_box_select();double_tap_still_clicks_twice();return failures?1:0;}
