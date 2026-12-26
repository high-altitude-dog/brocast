import math,glob,datetime as dt,re,sys
import numpy as np
C=299792458.0; WE=7.2921151467e-5; MU=dict(G=3.986005e14,E=3.986004418e14,C=3.986004418e14); G0=dt.datetime(1980,1,6)
def gps(y,mo,d,h,mi,s): return (dt.datetime(int(y),int(mo),int(d),int(h),int(mi),int(float(s)))-G0).total_seconds()
class Eph: pass
def rinex(path):
    out=[]; L=open(path).read().split('\n'); i=next(k for k,l in enumerate(L) if 'END OF HEADER' in l)+1; n=dict(G=8,E=8,C=8,J=8,R=4,S=4,I=8)
    f=lambda l,k:float((l[4+19*k:23+19*k].replace('D','E')).strip() or 0)
    while i<len(L):
        l=L[i]
        if not l[:1] in n or not l[1:3].strip().isdigit(): i+=1; continue
        k=n[l[0]]
        if l[0] in 'GEC':
            e=Eph(); e.id=l[:3]; b=[[f(L[i+j],q) for q in range(4)] for j in range(1,8)]; off=14 if l[0]=='C' else 0
            e.toc=gps(l[4:8],l[9:11],l[12:14],l[15:17],l[18:20],l[21:23])+off; e.af=[float(l[23+19*q:42+19*q].replace('D','E')) for q in range(3)]
            (_,e.crs,e.dn,e.m0),(e.cuc,e.e,e.cus,e.sa),(toe,e.cic,e.om0,e.cis),(e.i0,e.crc,e.w,e.omd),(e.idot,src,wk,_),(acc,e.health,_,_)=b[:6]
            e.toe=(wk+(1356 if l[0]=='C' else 0))*604800+toe+off; e.src=int(src); e.acc=acc; e.tow_toe=toe; out.append(e)
        i+=k
    return out
def pos(e,t):   # earth-fixed at time t (GPS seconds)
    A=e.sa**2; n=math.sqrt(MU[e.id[0]]/A**3)+e.dn; tk=t-e.toe; M=e.m0+n*tk; E=M
    for _ in range(12): E=E-(E-e.e*math.sin(E)-M)/(1-e.e*math.cos(E))
    v=math.atan2(math.sqrt(1-e.e**2)*math.sin(E),math.cos(E)-e.e); p=v+e.w; s2,c2=math.sin(2*p),math.cos(2*p)
    u=p+e.cus*s2+e.cuc*c2; r=A*(1-e.e*math.cos(E))+e.crs*s2+e.crc*c2; i=e.i0+e.idot*tk+e.cis*s2+e.cic*c2
    om=e.om0+(e.omd-WE)*tk-WE*e.tow_toe; x,y=r*math.cos(u),r*math.sin(u)
    return np.array([x*math.cos(om)-y*math.cos(i)*math.sin(om),x*math.sin(om)+y*math.cos(i)*math.cos(om),y*math.sin(i)]),E
def clock(e,t,E): d=t-e.toc; return e.af[0]+e.af[1]*d+e.af[2]*d*d-4.442807633e-10*e.e*e.sa*math.sin(E)
def sp3(path,every=1):
    out=[]; t=None; k=-1
    for l in open(path):
        if l[0]=='*': k+=1; y,mo,d,h,mi,s=l[1:].split(); t=gps(y,mo,d,h,mi,s)
        elif l[0]=='P' and k%every==0: 
            x=[float(l[4+14*j:18+14*j]) for j in range(4)]; 
            if any(x[:3]): out.append((l[1:4],t,np.array(x[:3])*1e3,x[3]*1e-6 if x[3]<900000 else None))
    return out
def geo(e): return e.id[0]=='C' and (int(e.id[1:])<=5 or int(e.id[1:])>=59)
