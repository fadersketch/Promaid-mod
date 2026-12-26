package com.maidsmart.client;

import com.maidsmart.angel.AngelVfx;
import java.util.LinkedHashMap;

import static com.maidsmart.angel.AngelStateNetworking.*;
import static com.maidsmart.client.AngelVfxPaint.*;

/** Render-thread tracks. Fields follow server samples, shells end on authoritative impact. */
final class AngelLegacySpellFx {
    private static final double TURN = Math.PI * 2;
    private static final C PINK = new C(1,.57,.84), AZURE = new C(.47,.74,1);
    private static final C AMBER = new C(1,.72,.27), FIRE = new C(1,.32,.055);
    private static final C SOUL = new C(.09,.91,1), VIOLET = new C(.43,.23,1);
    private record Track(ClientFx e, V from, V at, long start, long duration) {}
    private static final LinkedHashMap<Integer,Track> tracks = new LinkedHashMap<>();

    static boolean accept(ClientFx e, long now) {
        int type = e.flags & FX_FIELD_MASK;
        long duration;
        if (e.kind == FX_END) {
            tracks.remove(e.id);
            return false;
        } else if (e.kind == FX_FIELD && (type == FX_FIELD_TORNADO ||
                type == FX_FIELD_MINI || type == FX_FIELD_METEOR)) {
            duration = 375;
        } else if (e.kind == FX_PROJ && e.flags == FX_STYLE_SHELL) {
            duration = Math.max(1,e.life) * 50L;
        } else if (e.kind == FX_IMPACT && (e.flags == FX_STYLE_WIND ||
                e.flags == FX_STYLE_SHELL || e.flags == FX_STYLE_METEOR)) {
            duration = e.flags == FX_STYLE_METEOR ? 1350 : e.flags == FX_STYLE_WIND ? 800 : 550;
        } else return false;
        Track old = tracks.remove(e.id);
        V at = new V(e.x,e.y,e.z);
        boolean follow = e.kind == FX_FIELD && old != null && old.e.kind == e.kind
                && (old.e.flags & FX_FIELD_MASK) == type && now-old.start < 160
                && old.at.sub(at).len() < 12;
        tracks.put(e.id,new Track(e,follow ? old.at : at,at,now,duration));
        if (tracks.size() > 160) tracks.remove(tracks.keySet().iterator().next());
        return true;
    }

    static void clear() { tracks.clear(); }
    static boolean isEmpty() { return tracks.isEmpty(); }
    static void prune(long now) { tracks.values().removeIf(t -> now-t.start >= t.duration); }

    static void draw(Paint p,long now) {
        for (Track t : tracks.values()) {
            ClientFx e = t.e;
            double ticks = Math.max(0,now-t.start)/50.0;
            double u = sat((now-t.start)/(double)t.duration);
            V o = lerp(t.from,t.at,sat(ticks));
            double dist = o.sub(p.eye).len();
            if (dist > 176) continue;
            boolean low = dist > 64 || tracks.size() > 32;
            if (e.kind == FX_IMPACT) impact(p,o,e,u,low);
            else if (e.kind == FX_PROJ) shell(p,o,new V(e.a,e.b,e.c),u);
            else if ((e.flags & FX_FIELD_MASK) == FX_FIELD_METEOR)
                meteor(p,o,e.a+ticks,1-ss(.32,1,u),low);
            else tornado(p,o,e,e.seed+ticks,1-ss(.32,1,u),low);
        }
    }

    // Shared cross-section for wind and fire. A thin hot ridge fades to a wider, coloured wake.
    private static void silk(Paint p,PathFn path,int n,WidthFn width,C light,C shade,AlphaFn opacity) {
        V mid = path.at(0), left = mid, right = mid, ahead = mid;
        double alpha = opacity.at(0);
        for (int j=0;j<=n;j++) {
            double t = j/(double)n;
            V q = j==0 ? mid : ahead;
            V next = j==n ? q : path.at((j+1.0)/n);
            V side = next.sub(mid).cross(p.eye.sub(q)).unit(X);
            double w = width.at(t), a = opacity.at(t);
            V l = q.aff(side,-w*.42), r = q.aff(side,w);
            if (j>0) {
                p.quadC(left,shade,0,mid,light,alpha,q,light,a,l,shade,0);
                p.quadC(mid,light,alpha,right,shade,0,r,shade,0,q,light,a);
            }
            left = l;
            right = r;
            mid = q;
            ahead = next;
            alpha = a;
        }
    }

    // Broad, twisted sheets give the vortex volume between the fine four-turn filaments.
    // Each strip has its own moving crest and a transparent trailing edge.
    private static void mantle(Paint p,V o,double phase,double base,double top,double h,
                               double fade,boolean gold,boolean mini,double direction) {
        int count = mini ? 3 : 7, steps = mini ? 21 : 44;
        for (int i=0;i<count;i++) {
            double start = i*TURN/count+phase*(1+i%3);
            double reach = .71+.33*rnd(i+7);
            double twist = direction*TURN*(.82+.83*rnd(i+15));
            double offset = .68+.29*rnd(i+37);
            C rim = gold ? (i%2==0 ? WARM : AMBER) : i%3==0 ? PINK : new C(.39,.88,1);
            C shade = gold ? new C(.96,.48,.12) : i%3==0 ? VIOLET : new C(.22,.38,.95);
            V prev = o, back = o, front = o;
            double alpha = 0;
            for (int j=0;j<=steps;j++) {
                double t = j/(double)steps, v = t*reach;
                double wave = Math.sin(phase*3-9*v+i);
                double a = start+twist*v+.21*wave;
                double y = h*v;
                double r = (base+(top-base)*Math.pow(v,1.18))*(offset+.093*wave+.25*t*t*t*t);
                double f = Math.sin(Math.PI*t);
                double light = fade*ss(0,.11,t)*ss(1,.76,t)*(.26+.24*wave*wave);
                double w = h*(.035+.105*f)*(.89+.36*wave);
                V q = rad(o,a,r,y);
                V l = rad(o,a-.29*direction,r*.89,y-w);
                V b = rad(o,a+.08*direction,r*1.026,y+w*.18);
                if (j>0) {
                    p.quadC(back,shade,0,prev,rim,alpha,q,rim,light,l,shade,0);
                    p.quadC(prev,rim,alpha,front,shade,0,b,shade,0,q,rim,light);
                }
                back = l;
                front = b;
                prev = q;
                alpha = light;
            }
        }
    }

    private static void windFoot(Paint p,V o,double spin,double radius,C c,double fade) {
        V ground = o.aff(Y,.075);
        p.disc(ground,radius,c,.42*fade);
        for (int i=0;i<3;i++) {
            double a = i*TURN/3+spin*4;
            p.groundRing(ground,radius*.86,radius*.048,c,.74*fade,a,1.76,true);
            p.groundRing(ground,radius,radius*.014,WHITE,.91*fade,a+.4,1.18,true);
        }
    }

    private static void tornado(Paint p,V o,ClientFx e,double time,double fade,boolean low) {
        boolean mini = (e.flags & FX_FIELD_MASK) == FX_FIELD_MINI;
        boolean player = (e.flags & FX_FIELD_ALT) != 0;
        boolean gold = !mini && (e.flags & FX_FIELD_EMPOWERED) != 0;
        double h = mini ? AngelVfx.miniTornadoHeight(e.a) : AngelVfx.tornadoHeight(e.a);
        double top = mini ? AngelVfx.miniTornadoFunnelRadius(e.a) : AngelVfx.tornadoFunnelRadius(e.a);
        double base = mini ? .16 : AngelVfx.tornadoBaseRadius(e.a);
        double spin = time * (mini ? (player ? .12 : -.031) : .025);
        double turns = mini ? (player ? 3 : -3.5) : 4;
        double head = Math.pow(mod1(time/(240+150*Math.floor(Math.max(0,e.a-4)))),.78);
        C inner = gold || mini && player ? WHITE : AZURE;
        C edge = gold ? AMBER : mini && player ? ICE : PINK;
        int n = low ? 52 : mini ? 76 : 144;
        double w = mini ? .057 : .083+top*.012;
        C shade = gold ? new C(1,.46,.11) : new C(.18,.44,1);
        double phase = mod(time,TURN/.05)*.05;
        if (!low) mantle(p,o,phase,base,top,h,fade,gold,mini,Math.signum(turns));
        PathFn funnel = u -> rad(o,spin+TURN*turns*u+.27*Math.sin(phase+11*u),
                (base+(top-base)*Math.pow(u,.85))*(1+.098*u*Math.sin(phase*2+17*u)),
                h*(u+.046*Math.sin(14*u+phase)*u));
        if (!low) {
            silk(p,funnel,n,u->w*(3.2+6*u+1.65*Math.sin(phase*4-46*u)),inner,shade,
                    u->fade*ss(0,.06,u)*ss(1,.91,u)*(.42+.46*bell(u-head,.12)));
            windFoot(p,o,spin,base+top*.26,edge,fade);
        }
        p.ribbon(funnel,n,u->w*(.39+.3*u+.23*Math.sin(38*u-phase*4)),u->inner.lerp(WHITE,.45+.36*bell(u-head,.12)),
                u->fade*ss(0,.035,u)*ss(1,.94,u)*(.61+.3*bell(u-head,.09)+.16*Math.cos(38*u-phase*4)),false);
        // Faster, counter-coloured stream follows the rising air with a changing separation.
        PathFn stream = u -> funnel.at(u).aff(Y,w*(2.7+3.8*Math.sin(23*u-phase*2)));
        p.ribbon(stream,n,u->w*(.33+.42*u),u->edge,
                u->fade*ss(0,.08,u)*ss(1,.92,u)*(.51+.46*Math.sin(33*u-phase*3)),false);
        if (!low) {
            for (int i=0;i<(mini?3:7);i++) {
                double v = mod1(time*.009+rnd(i+31));
                V q = funnel.at(v);
                double light = fade*Math.sin(Math.PI*v);
                p.glow(q,w*8,inner,.87*light);
                p.star(q,w*(5+4*rnd(i+2)),WHITE,light,phase+i,.57);
            }
        }
        // Wind shear breaks the outline into overlapping, tapered wisps.
        int count = low ? 9 : mini ? 14 : 32;
        for (int i=0;i<count;i++) {
            double v = mod1(rnd(i+9)+time*(.002+.003*rnd(i)));
            double a = spin+TURN*turns*v+rnd(i+31)*TURN;
            double r = (base+(top-base)*Math.pow(v,.85))*(.85+.32*rnd(i+17));
            double alpha = fade*Math.sin(Math.PI*v)*(.36+.54*rnd(i+37));
            C tint = i%3 == 0 ? inner : edge;
            double len = .82+2.27*rnd(i+61);
            PathFn wisp = u -> rad(o,a+Math.signum(turns)*u*len,r*(1+.11*u),
                    h*(v+.106*u+.024*Math.sin(a+5*u)));
            if (!low && i%3==0)
                silk(p,wisp,16,u->w*(2+4*v)*Math.sin(Math.PI*u),tint,shade,u->alpha*.81);
            p.ribbon(wisp,low?7:14,u->w*(.33+.54*v)*Math.sin(Math.PI*u),
                    u->tint.lerp(WHITE,.58*u),u->alpha,false);
            if (!low) p.glow(wisp.at(.68),w*4,tint,alpha*.63);
        }
        for (int i=0;i<10;i++) {
            V tip = rad(o,spin+i*TURN/10,top,h*(.98+.027*Math.sin(i+time*.07)));
            p.glow(tip,top*.43,inner,fade*.26);
            V dust = rad(o,spin*3+i*2.4,base+.6*rnd(i),.12+.5*rnd(i+3));
            p.seg(dust,dust.aff(Y,w*1.6),w*.36,edge,fade*.65,0,0);
        }
        if (!low && !mini) {
            for (int i=0;i<112;i++) {
                double v = mod1(time*.006+rnd(i+99));
                double r = (base+(top-base)*Math.pow(v,.85))*(.8+.38*rnd(i+13));
                double a = spin+TURN*(4*v+rnd(i+43));
                V q = rad(o,a,r,h*v);
                C tint = i%3==0 ? edge : WHITE;
                double light = fade*Math.sin(Math.PI*v);
                if (i%4==0) {
                    double size = w*(.88+1.19*rnd(i+3))*light;
                    V axis = spin(X,Z,a+1.57).aff(Y,.48), side = axis.cross(p.eye.sub(q)).unit(Y);
                    V hi = q.aff(axis,1.6*size), lo = q.aff(axis,-size);
                    p.quadC(hi,WHITE,light,q.aff(side,size*.48),tint,light,
                            lo,edge,.21*light,q.aff(side,-size*.31),edge,light);
                    p.glow(q,w*4,tint,.76*light);
                    if (i%12==0) p.star(q,w*5,WHITE,light*light,a,.52);
                } else p.seg(q,rad(o,a-.09,r,h*v-.13),w*.25,tint,light,0,0);
            }
        }
        if (mini) return;
        for (int j=0;j<3;j++) {
            double strength = fade*ss(j==0?5:j==1?7:8,j==0?6:j==1?8:9,e.a);
            if (strength<=0 || j==2 && player) continue;
            boolean outer = j==2;
            double b = outer ? base*1.55+.35 : base+.4;
            double r = outer ? top*1.34+1.4 : top;
            double height = h*(outer ? 1.16 : j==0 ? .55 : .82);
            double angle = outer ? .8-1.9*spin : j*Math.PI-1.7*spin;
            PathFn wall = u->rad(o,angle-TURN*(outer?3.5:3)*u,b+(r-b)*u,height*u);
            p.ribbon(wall,n,u->w*(.5+u),u->edge.lerp(inner,u*.4),
                    u->strength*.69*Math.sin(Math.PI*u),false);
            for (int k=1;k<9;k++) {
                V q = wall.at(mod1(k*.113+time*.004));
                p.seg(q,q.aff(Y,w*2),w*.35,AMBER,strength*.85,0,0);
            }
        }
    }

    private static void shell(Paint p,V o,V end,double u) {
        V q = lerp(o,end,u);
        V tail = lerp(o,end,Math.max(0,u-.25));
        p.seg(tail,q,.015,FIRE,0,.15,.72);
        p.seg(tail,q,0,AMBER,0,.054,1);
        p.glow(q,.91,FIRE,.94);
        p.star(q,.44,WARM,.95,u*2,.55);
        p.glow(o,.62,AMBER,.75*(1-ss(0,.25,u)));
    }

    private static void meteor(Paint p,V o,double time,double fade,boolean low) {
        V drift = new V(1.8,4,1.8);
        V[] axes = basis(drift.unit(Y));
        p.glow(o,2.6,FIRE,.94*fade);
        p.glow(o,1.15,WARM,.58*fade);
        if (!low) {
            PathFn heart = u->o.aff(drift,u-.08);
            silk(p,heart,12,u->1.62*Math.pow(1-u,.65),AMBER,FIRE,u->fade*(1-u));
            p.ribbon(heart,14,u->.43*Math.sin(Math.PI*Math.pow(u,.38)),u->WARM.lerp(AMBER,u),
                    u->fade*(1-u),false);
        }
        for (int i=0;i<(low?8:18);i++) {
            double a = TURN*rnd(i+7)+time*.12;
            double r = .49+.29*(i%3);
            double length = .61+.72*rnd(i+29)+.13*Math.sin(time*.51+i);
            C c = i%3==1 ? SOUL : FIRE;
            PathFn flame = u->o.aff(drift,length*(u-.12))
                    .aff(spin(axes[0],axes[1],a+u*(c==SOUL?-2.3:2.3)),r*Math.sin(Math.PI*Math.pow(u,.56)))
                    .aff(axes[1],.22*u*Math.sin(12*u-time*.55+a));
            if (!low && i%2==0) silk(p,flame,15,u->.49*(1-u),c,c,u->fade*(1-u)*.7);
            p.ribbon(flame,14,u->(.085+.14*r)*(1-u),u->c.lerp(WARM,.88*bell(u,.24)),
                    u->fade*(1-.76*u),false);
            double t = mod1(time*.044+rnd(i));
            V spark = flame.at(t).aff(spin(axes[0],axes[1],a),.38);
            p.seg(spark,spark.aff(drift,.12),.06,c,fade*(1-t),0,0);
            if (i%3==0) p.glow(flame.at(.34),.89,c,fade*.43);
        }
        p.star(o,1.43,WARM,fade,time*.067,.52);
    }

    private static void eruption(Paint p,V o,double radius,double seed,double u,boolean low) {
        double flash = bell(u,.125);
        p.disc(o,radius*eo(sat(4*u)),AMBER,.83*(1-ss(.08,.53,u)));
        p.glow(o.aff(Y,radius*.2),radius*1.29,AMBER,.64*flash);
        p.star(o.aff(Y,radius*.24),radius*1.54,WARM,flash,.08,.42);
        for (int i=0;i<(low?6:15);i++) {
            double k = seed+i*23, a = i*2.4+seed;
            boolean blue = i%3==1;
            double t = sat((u-(blue?.047:0))*(1.12+.71*rnd(k+1)));
            if (t<=0 || t>=1) continue;
            C c = blue ? SOUL : FIRE;
            double h = radius*(.44+.87*rnd(k+2))*Math.sin(Math.PI*Math.pow(t,.58));
            double d = radius*(.49+.69*rnd(k+3))*eo(t);
            double alpha = ss(0,.085,t)*ss(1,.33,t);
            PathFn jet = v -> rad(o,a+v*(blue?-.42:.39),d*(.45+.76*v),
                    h*(v+.18*Math.sin(5*v+t*4)*v)+radius*.37*t*t);
            if (!low) silk(p,jet,10,v->radius*.19*(1-v*v),c,c,v->alpha*.77);
            p.ribbon(jet,11,v->radius*.061*(1-v*v),v->c.lerp(blue?ICE:AMBER,1-v),
                    v->alpha*(1-.48*v),false);
            if (!low) p.glow(jet.at(.54),radius*.32,c,.38*alpha);
            if (i%4==0) p.star(jet.at(.94),radius*.18,WARM,alpha,a,.6);
        }
        if (low) return;
        for (int i=0;i<4;i++) {
            double a = i*TURN/4+seed+u*2.1;
            double outer = radius*eo(sat(u*1.46));
            p.groundRing(o,outer,radius*.018,WARM,.96*(1-ss(.19,.64,u)),a,1.32,true);
            p.groundRing(o,outer*.74,radius*.042,SOUL,.76*Math.sin(Math.PI*u),a+.38,1.08,true);
        }
    }

    private static void impact(Paint p,V o,ClientFx e,double u,boolean low) {
        boolean wind = e.flags == FX_STYLE_WIND, big = e.flags == FX_STYLE_METEOR;
        double r = Math.max(.35,e.a)*(big || wind ? 1 : .42);
        double fade = 1-ss(.11,1,u);
        C color = wind ? ICE : FIRE;
        V center = o.aff(Y,.08);
        if (big) eruption(p,center,r,e.seed,u,low);
        p.glow(center,r*.86,color,fade*(big?.38:.71));
        if (!big) p.star(center,r*.67,WARM,bell(u,.16),.12,.46);
        p.groundRing(center,r*eo(u),.035+r*.026*fade,color,.62*fade,0,TURN,false);
        int count = low ? 9 : big ? 48 : wind ? 22 : 13;
        for (int i=0;i<count;i++) {
            double seed = e.seed+i*17.0;
            double a = rnd(seed)*TURN+(wind ? u*2 : 0);
            double d = r*(.27+.84*rnd(seed+2));
            double h = r*(.21+.83*rnd(seed+4));
            C c = wind ? (i%3==0 ? PINK : ICE) : big && i%3==0 ? SOUL : i%5==0 ? WHITE : AMBER;
            double t = sat(u*(1+.62*rnd(seed+6)));
            V q = rad(center,a,d*eo(t),h*(wind ? t : 3*t*(1-t)));
            V tail = rad(center,a,d*eo(t)*.89,q.y-center.y-h*.09*(1-2*t));
            p.seg(q,tail,.021+.009*r,c,1-t,0,0);
            if (!low && i%4==0) {
                p.glow(q,r*.22,c,(1-t)*.64);
                if (big) p.star(q,r*.13,c,Math.sin(t*Math.PI),a,.56);
            }
        }
    }

    // Entity-local coordinates. Keep the channel fixed between successive flashes.
    static void lightning(Paint p,int id,double age) {
        double flash = .47+.53*bell(mod(age,4),1.18);
        double seed = id*37.0+Math.floor(age/4)*113;
        V o = new V(0,.06,0), q = o;
        for (int i=1;i<=72;i++) {
            double y = i*128.0/72;
            double k = seed+i*13;
            V next = rad(o,rnd(k)*TURN,(.48+1.46*rnd(k+1))*sat(y/6),y)
                    .aff(X,Math.sin(y*.19+seed)*Math.min(y*.22,2.4));
            V bend = rad(lerp(q,next,.5),rnd(k+7)*TURN,.17+.38*rnd(k+6),0);
            channel(p,q,bend,.123,flash);
            channel(p,bend,next,.123,flash);
            if (i%6==3 || i<17 && i%6==1) {
                V branch = next;
                double a = rnd(k+2)*TURN;
                for (int j=1;j<=7;j++) {
                    V tip = rad(next,a+.33*(rnd(k+j)-.5),j*1.07,-Math.min(y,j*(.72+rnd(k+j+4)*.59)));
                    channel(p,branch,tip,.074*(8-j)/7,flash*(1-j*.095));
                    if (j==3 && y<46) {
                        V fork = rad(tip,a+1.06,1.31,-.53);
                        channel(p,tip,fork,.038,flash*.88);
                        channel(p,fork,rad(fork,a+.57,1.74,-.87),.015,flash*.63);
                    }
                    branch = tip;
                }
            }
            q = next;
        }
        // A second, hot pulse blooms outwards after contact, independent of the re-strike.
        double t = sat(age/9), light = 1-ss(.18,1,t);
        p.disc(o,3.8,AMBER,.67*flash);
        p.glow(o.aff(Y,.54),5.6,AMBER,flash);
        p.glow(o.aff(Y,1.3),3.8,FIRE,.75*flash);
        p.glow(o.aff(Y,2),3.6,AZURE,flash*.8);
        p.star(o.aff(Y,.38),4.8,WARM,flash,.05,.51);
        if (light>0) {
            p.groundRing(o,3.55*eo(t),.091,AMBER,light,0,TURN,false);
            for (int i=0;i<5;i++) {
                double a = i*TURN/5+t*1.8;
                p.groundRing(o,4.24*eo(t),.049,WARM,light,a,.97,true);
                V tip = rad(o,a,2.14*eo(t),(.65+2.85*rnd(i+id))*Math.sin(Math.PI*t));
                p.seg(o,tip,.127,AMBER,.86*light,0,0);
                p.seg(o,tip,.037,WARM,light,0,0);
            }
        }
        for (int i=0;i<36;i++) {
            double v = mod1(age*.086+rnd(id+i)), a = i*2.4;
            V spark = rad(o,a,(1.3+2.1*rnd(i))*eo(v),v*(1-v)*(3+8*rnd(i+7)));
            p.seg(spark,spark.aff(Y,.47*(1-v)),.052,AMBER,1-v,0,0);
            if (i%5==0) p.star(spark,.45,WARM,1-v,a,.68);
        }
        p.flushLight();
    }

    private static void channel(Paint p,V a,V b,double w,double flash) {
        V overlap = b.sub(a).unit(Y).mul(w*.48);
        a = a.sub(overlap);
        b = b.add(overlap);
        V side = b.sub(a).cross(p.eye.sub(a)).unit(X).mul(8.7*w);
        double aura = .71*flash;
        C tint = AZURE.lerp(AMBER,ss(4,0,a.y));
        p.quadC(a.sub(side),VIOLET,0,a,tint,aura,b,tint,aura,b.sub(side),VIOLET,0);
        p.quadC(a,tint,aura,a.add(side),VIOLET,0,b.add(side),VIOLET,0,b,tint,aura);
        p.seg(a,b,2.25*w,ICE,.52*flash);
        p.seg(a,b,w,WHITE,.19+.81*flash);
    }
}
