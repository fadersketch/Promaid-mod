#version 150

in vec4 tint;
in vec2 uv;
in vec3 viewPos;
out vec4 fragColor;

float bell(float x) { return exp(-x*x); }

void main() {
    float a = tint.a;
    if (uv.x < -1.5) {
        // Camera-facing local bloom. Zero coverage adds light without hiding petals.
        vec2 q = vec2(uv.x + 3.0, uv.y);
        float rr = dot(q,q);
        float glow = max(0.0, exp(-4.6*rr)-0.011);
        if (uv.x < -4.5) {
            q.x += 3.0;
            rr = dot(q,q);
            glow = exp(-21.0*rr) + 0.6*exp(-5.0*rr-49.0*min(abs(q.x),abs(q.y)));
        }
        fragColor = vec4(tint.rgb * (0.36*a*glow), 0.0);
        return;
    }
    if (uv.x < 0.0) {
        fragColor = vec4(tint.rgb*a, a);
        return;
    }

    float seed = dot(tint.rg,vec2(65280.0,255.0)) * (6.2831853/65535.0);
    float u = uv.y;
    float x = uv.x*2.0-1.0;
    vec3 normal = cross(dFdx(viewPos),dFdy(viewPos));
    normal *= inversesqrt(max(dot(normal,normal),1e-16));
    float facing = abs(dot(normal,normalize(-viewPos)));
    float hue = .5+.5*sin(seed*4.03);
    float run = x*(.86+.19*u)+.034*sin(u*6.0+seed);
    float fold = .108*cos(4.5*run+seed*.61)-.08*run*run;
    float tilt = .075*facing+.055*normal.y+.042*cos(seed*2.71);
    float light = smoothstep(.065,1.0,u+fold+tilt);
    float rim = smoothstep(.84,.99,abs(x));
    float rib = bell(run*49.0)+.34*bell((abs(run)-.48)*55.0);
    float grain = pow(.5+.5*cos(53.0*run+.64*sin(u*13.0+seed)),8.0)*sin(u*3.14);
    float moving = bell(10.0*(u+.18*x-.58-.18*(2.0*tint.b-1.0)));
    vec3 base = mix(vec3(.135,.275,.49),vec3(.295,.287,.47),hue);
    vec3 silk = mix(vec3(.51,.717,.886),vec3(.735,.757,.923),hue);
    vec3 tone = mix(base,silk,smoothstep(0.0,.52,light));
    tone = mix(tone,vec3(.99,.979,.954),smoothstep(.38,.91,light));
    tone *= .935+.047*sin(run*4.0+seed)+.033*cos(13.0*u+seed);
    tone += vec3(.15,.13,.112)*moving+vec3(.12,.153,.166)*(rib+.22*grain);
    tone += vec3(.13,.16,.20)*rim+vec3(.10,.11,.13)*smoothstep(.952,1.0,u);
    tone = mix(vec3(dot(tone,vec3(.2126,.7152,.0722))),tone,.56*1.56+.1);
    tone = mix(tone,vec3(.92,.98,1.0),smoothstep(.977,.996,abs(x))*.85);
    // Leave room for the overlaid stamen and glints in the game's LDR buffer.
    vec3 peak = max(tone - .68, vec3(0.0));
    tone = min(tone,vec3(.68)) + peak/(1.0+1.85*peak);
    fragColor = vec4(tone*a,a);
}
