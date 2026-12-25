// Replay the same accounts and changes under four scheduling rules.
#include <algorithm>
#include <cassert>
#include <cstdint>
#include <fstream>
#include <iostream>
#include <queue>
#include <vector>
using namespace std;
struct Plan { float edit, due, classic, ai, ready; };
struct Row { uint8_t source, day[10], pad; Plan plan[3]; };
static_assert(sizeof(Row)==72);
constexpr int ms[]={520,820,1120,1620,2120,3120,5120};
constexpr int pct[]={0,0,34,40,40,48,48};
constexpr int lengths[]={31,28,31,30,31,30,31,31,30,31};
int main(int argc,char** argv) {
    if(argc!=2) return 2;
    const int n=stoi(argv[1]);
    vector<Row> rows(n);
    ifstream in("rows.bin",ios::binary);
    if (!in.read(reinterpret_cast<char*>(rows.data()),sizeof(Row)*n) || in.peek()!=EOF) return 3;
    vector<vector<int>> ids(7);
    for(int i=0;i<n;++i) ids.at(rows[i].source).push_back(i);
    cout<<"policy,month,source,visits,snapshots,display,fresh,prior_bill,prep,reads,peak_day,peak_hour,new_visits\n";
    for(int b=0;b<7;++b) {
        const int size=ids[b].size(), cap=size*pct[b]/100;
        // Scale the 12M hourly limit down for smaller stress cases.
        const int hourly=max(1,n/800);
        vector<int> warm(size,-999);
        for(int u=0;u<size;++u) {
            int base=-212;
            for(int m=0;m<7;++m) {
                int day=rows[ids[b][u]].day[m];
                if(day) warm[u]=base+day;
                base+=lengths[m];
            }
        }
        for(int mode=0;mode<4;++mode) {
            auto saved=warm;
            int base=0;
            for(int m=7;m<10;++m) {
                vector<vector<int>> due(32);
                vector<int> job(size);
                int visits=0,snap=0,display=0,fresh=0,old=0,prep=0,reads=0,peak=0,load[32]={},cold=0;
                for(int u=0;u<size && cap;++u) {
                    auto p=rows[ids[b][u]].plan[m-7];
                    if(mode==0 ? p.classic>0 : p.ai>.15f) due.at(int(p.due)).push_back(u);
                }
                priority_queue<pair<float,int>> q;
                for(int d=1;d<=lengths[m];++d) {
                    for(int u:due[d]) {
                        auto p=rows[ids[b][u]].plan[m-7];
                        float score=mode==0?p.classic:p.ai;
                        if(mode==2) score+=.05f*d; // reduce priority as a window ages
                        q.emplace(score,-u);
                    }
                    int ceiling=mode==3?min(cap,int(int64_t(cap)*d/20)):cap;
                    for(int h=0;h<4;++h) {
                        int count=0;
                        while(!q.empty() && count<hourly && prep<ceiling) {
                            int u=-q.top().second;
                            q.pop();
                            const auto &r=rows[ids[b][u]];
                            if(r.day[m] && r.day[m]<d) continue; // visit already observed
                            assert(d>=r.plan[m-7].ready);
                            job[u]=d;
                            ++prep; ++load[d]; ++count;
                        }
                        peak=max(peak,count);
                    }
                }
                assert(peak<=hourly && prep<=cap);
                for(int u=0;u<size;++u) {
                    const auto &r=rows[ids[b][u]];
                    auto p=r.plan[m-7];
                    int d=r.day[m];
                    if(d && saved[u]==-999) ++cold;
                    if(job[u]) saved[u]=base+job[u];
                    if(!d) continue;
                    ++visits;
                    bool hit=base+d-saved[u]<90;
                    // Conservatively require a current-cycle confirmation, even before readiness.
                    bool prior=saved[u]<base+p.ready;
                    bool valid=hit && !prior && !(p.edit>job[u] && p.edit<=d);
                    snap+=hit; display+=hit||ms[b]<1000; old+=hit&&prior;
                    fresh+=(hit?(job[u]?130:570)+20+(valid?0:ms[b]):ms[b]+20)<1000;
                    if(!valid) {++reads; ++load[d];}
                    saved[u]=base+d;
                }
                cout<<mode<<","<<m+1<<","<<b+1<<","<<visits<<","<<snap<<","<<display<<","<<fresh<<","<<old<<","<<prep<<","<<reads<<","<<*max_element(load,load+32)<<","<<peak<<","<<cold<<"\n";
                base+=lengths[m];
            }
        }
    }
}
