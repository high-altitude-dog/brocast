# What phones in six places would hear, from the PRECISE orbits and clocks (not the broadcast ones): arrival time, satellite, the reading of its clock.
from orb import *
D='data/'; P=[(51.5074,-.1278,40),(39.9076,1.4,5),(-33.8688,151.2093,30),(15.5524,73.7517,3),(69.6492,18.9553,10),(-22.9711,-43.1822,8)]
def ecef(la,lo,h):
    a=6378137.0;e2=6.69437999014e-3;la,lo=math.radians(la),math.radians(lo);n=a/math.sqrt(1-e2*math.sin(la)**2)
    return np.array([(n+h)*math.cos(la)*math.cos(lo),(n+h)*math.cos(la)*math.sin(lo),(n*(1-e2)+h)*math.sin(la)])
import subprocess
rows=[]
def run(path,step,want,hours):
    by={}
    for sv,t,x,k in sp3(path): by.setdefault(sv,{})[t]=(x,k)
    ts=sorted({t for v in by.values() for t in v}); 
    for sv,v in by.items():
        if sv[0] not in want: continue
        for t in ts:
            h=(t%86400)/3600
            if h not in hours or t not in v or v[t][1] is None or t-step not in v or t+step not in v: continue
            x,k=v[t]; vel=(v[t+step][0]-v[t-step][0])/(2*step); # central difference; the earth-fixed speed plus the turn gives the inertial one
            # better: 4th order where there is data
            if t-2*step in v and t+2*step in v: vel=(8*(v[t+step][0]-v[t-step][0])-(v[t+2*step][0]-v[t-2*step][0]))/(12*step)
            rel=-2*np.dot(x,vel)/C**2   # x . (w x x) = 0, so the turn makes no difference
            for i,p in enumerate(P):
                q=ecef(*p); tau=.075
                for _ in range(5):
                    a=WE*tau; y=np.array([x[0]*math.cos(a)+x[1]*math.sin(a),x[1]*math.cos(a)-x[0]*math.sin(a),x[2]]); r=np.linalg.norm(y-q); tau=r/C
                el=math.degrees(math.asin(np.dot(y-q,q)/r/np.linalg.norm(q)))
                if el<8: continue
                rows.append((i,round(t*1e9)+round(tau*1e9),(1 if sv[0]=='G' else 6)*1000+int(sv[1:]),round(t*1e9)+round((k+rel)*1e9)))
run(D+'esafin353.sp3',300,'GE',(6,14,21)); n=len(rows)
for d in (354,356,359): run(D+f'IGS0OPSRAP_2026{d}0000_01D_15M_ORB.SP3',900,'G',(9,18))
rows.sort(); open('heard.txt','w').write('\n'.join(' '.join(map(str,r)) for r in rows)+'\n'); print(len(rows),'signals,',n,'on the day')
