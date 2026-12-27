#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform vec3 uColor;
uniform vec2 uFinish;
uniform mediump vec2 uExtent;
uniform bool uBackdrop;
uniform bool uGlass;
uniform float uShadowY;
uniform float uReveal;
uniform float uPhase;
uniform float uGuide;
uniform mediump float uPower;
uniform float uFound;
varying mediump vec3 vNormal;
varying mediump vec3 vSurface;
varying mediump vec3 vPosition;

float hash(vec2 p) {
    vec3 q = fract(p.xyx * vec3(.1031, .1030, .0973));
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float stars(vec2 p) {
    vec2 cell = floor(p);
    float seed = hash(cell);
    vec2 offset = fract(p) - .2 - .6 * vec2(seed, hash(cell + 7.0));
    return smoothstep(.83, 1.0, seed) * (1.0 - smoothstep(.0, .065, length(offset)));
}

// A few low-frequency contours, independent of the star layer. No map data.
float contours(vec2 p) {
    vec2 q = p + .071*sin(4.0*p.yx + vec2(.5,1.3)) + .019*sin(10.0*p + 5.0*p.yx);
    float h = length((q-vec2(-.87,.45))*vec2(.77,1.0));
    h = min(h, length((q-vec2(.96,-.74))*vec2(.77,1.0)));
    float level = h*12.0;
    float ink = abs(fract(level+.5)-.5);
    float accent = 1.0-smoothstep(.0,.25,abs(fract(level*.2+.5)-.5));
    return (1.0-smoothstep(.0,.041+.025*accent,ink))*(.48+.52*accent)*(1.0-smoothstep(.22,.96,h));
}

// B8b: the switch moves horizontally across the bottom edge.
vec3 switchGuide(vec3 color) {
    vec2 p = vSurface.xz * 74.0 - vec2(.0, -2.7);
    float pulse = .5-.5*cos(31.0*uPhase);
    float tip = -4.0 - 2.0*pulse;
    float head = abs(p.x-tip-abs(p.y)) + 3.0*max(abs(p.y)-2.5,0.0);
    float shaft = max(abs(p.y),max(tip-p.x,p.x-4.0));
    float ink = min(head,shaft);
    float guide = smoothstep(.5,.95,uGuide) * (1.0-uPower);
    return mix(color, vec3(.90,.99,1.0), guide*(1.0-smoothstep(.34,.62,ink)));
}

void main() {
    vec3 blue = vec3(.15,.66,1.0);
    if (uBackdrop) {
        vec2 p = vSurface.xy * uExtent;
        float fade = 1.0 - smoothstep(.75, 1.0, abs(vSurface.y));
        float halo = exp(-2.9 * dot(p,p));
        vec2 ground = (p - vec2(-.08, uShadowY-.08)) * vec2(1.7, 10.0);
        float shadow = exp(-1.6 * dot(ground, ground));
        vec3 dark = vec3(6.0, 10.0, 18.0) / 255.0;
        vec3 light = halo * vec3(.054,.205,.32);
        // A slow, seamless orbit gives the two layers different apparent depths.
        vec2 drift = vec2(sin(uPhase), cos(uPhase));
        vec2 q = p + .08 * drift;
        float dust = stars(q * 22.0);
        float bright = stars((p + .18 * drift.yx) * 11.0);
        float band = q.y - .72*q.x + .19*sin(3.0*q.x + drift.x);
        light += vec3(.035,.12,.19) * exp(-5.0*band*band) * (.58+.18*sin(8.0*q.x));
        vec2 dusk = p-vec2(-.59,-.34);
        light += vec3(.24,.09,.024) * exp(-4.1*dot(dusk,dusk));
        light += vec3(.105,.205,.29) * contours(p + .018*drift) * smoothstep(.11,.7,uReveal);
        light += vec3(.56,.78,1.0) * (.48*dust + .9*bright) * (1.0 + .85*sin(3.14159*uFound));
        light += blue * .055 * exp(-.28*dot(ground,ground));
        gl_FragColor = vec4((dark + light * fade) * (1.0 - .88*shadow*fade), 1.0);
        return;
    }

    vec3 n = normalize(vNormal);
    vec3 eye = vec3(0.0, 0.0, 1.0);
    float sweep = (uReveal-.50)*3.2;
    float stripe = vPosition.x - .38*vPosition.y - sweep;
    if (uGlass) {
        float angle = 1.0 - abs(n.z);
        vec2 pane = (vSurface.xy*74.0-vec2(.0,25.75))/vec2(24.5,12.5);
        float sky = .5+.5*dot(pane,vec2(-.25,.78));
        float reflection = .085*exp(-18.0*stripe*stripe) + .11*angle*angle + .075*sky*sky;
        float edge = 1.0-smoothstep(.88,1.0,max(abs(pane.x),abs(pane.y)));
        gl_FragColor = vec4((vec3(.014,.032,.048) + vec3(.50,.80,1.0)*reflection)*(.56+.44*edge),1.0);
        return;
    }
    vec3 key = normalize(vec3(.64, 1.16, 1.42) - .68*vPosition);
    float metal = uFinish.y;
    float plastic = step(.8, uColor.r);
    float grain = hash(floor(vSurface.xy*530.0 + vSurface.z*193.0)) - .5;
    vec3 mm = vSurface*74.0;
    // Keep fine variations in object space so the grain follows the case during a drag.
    float layers = sin(11.0*mm.z + .28*grain);
    vec3 rgb = mix(uColor, vec3(.97,.371,.065)*(1.0+.018*layers), plastic);
    float diffuse = .14 + 1.05*max(dot(n,key),0.0) + .17*max(n.z,0.0);
    vec3 lighting = rgb * rgb * diffuse * (1.0 - .63 * metal);
    float highlight = pow(max(dot(n,normalize(key+eye)),0.0),mix(155.0,40.0,uFinish.x));
    lighting += highlight * mix(vec3(.23,.115,.045),vec3(.82,.92,1.0),metal);
    lighting *= mix(.48,1.0,smoothstep(-.92,.1,vPosition.y));
    vec3 r = reflect(-eye,n);
    float strip = pow(max(dot(n,normalize(vec3(-.92,.25,-.27))),0.0),28.0);
    float rim = pow(max(dot(n,normalize(vec3(.93,.46,-.17))),0.0),7.0);
    lighting += vec3(.19,.62,1.0)*strip + vec3(1.0,.66,.29)*rim;
    lighting += vec3(.38,.63,.94) * metal * (.05+.62*exp(-22.0*pow(abs(r.y-.34),2.0)));
    lighting += vec3(.21,.16,.115)*exp(-14.0*stripe*stripe)*max(n.z,.0);
    // Long studio softboxes reflected along the moulded edges.
    float softbox = exp(-28.0*abs(r.y-.67)) + .6*exp(-26.0*abs(r.x+.57));
    lighting += vec3(.65,.53,.42)*softbox*(.2+.8*smoothstep(-.8,.4,vPosition.y));
    lighting += vec3(.57,.18,.05)*smoothstep(.59,.87,vPosition.y);
    if (mm.z < -21.4 && mm.z > -21.7 && plastic > .5) {
        vec2 lever = max(abs(mm.xy-vec2(1.7,14.0))-vec2(8.5,25.0),.0);
        vec2 foot = max(abs(mm.xy-vec2(.0,44.0))-vec2(26.,5.8),.0);
        lighting *= 1.0 - .52*exp(-.045*min(dot(lever,lever),dot(foot,foot)));
    }
    if (mm.z > 18.0 && plastic > .5) {
        float screw = length(abs(mm.xy-vec2(.0,-2.6))-vec2(23.5,53.5));
        vec2 bezel = abs(mm.xy-vec2(.0,25.75))-vec2(25.2,13.3);
        lighting *= .4+.6*smoothstep(.0,.8,min(max(bezel.x,bezel.y),screw-2.4));
        // Recessed lettering under the display.
        if (abs(mm.y+22.1)<3.3 && abs(mm.x)<24.0 && mm.z<21.48) lighting *= .08;
    }
    if (mm.x < -36.5 && mm.y > 5.0) {
        vec2 cap = vec2(abs(mm.y-25.775)-9.875,mm.z-3.7);
        float dist = length(cap);
        lighting *= mix(.15,1.0,smoothstep(8.9,11.4,dist)*plastic + (1.0-plastic));
        if (metal > .6 && dist < 9.1) {
            float polish = .5+.5*cos(2.0*atan(cap.x,cap.y+.00001)+1.2);
            lighting += vec3(.64,.74,.84) * (polish*.48 + .55*exp(-5.0*abs(dist-8.8)));
            lighting *= .39 + .61*smoothstep(5.5,6.1,dist);
        }
    }
    vec3 color = sqrt(clamp(lighting,0.0,1.0));
    // Cross recesses on the visible screw heads.
    vec2 screw = abs(mm.xy-vec2(.0,-2.6))-vec2(23.5,53.5);
    if ((mm.z > 21.3 && length(screw)<2.2) ||
        (mm.y < -59.25 && length(vec2(abs(mm.x)-9.5,mm.z-8.1))<2.1)) {
        if (mm.y < -59.25) screw = vec2(abs(mm.x)-9.5,mm.z-8.1);
        vec2 slot = abs(mat2(.91,.414,-.414,.91)*screw);
        float crossSlot = max(min(slot.x,slot.y)-.24,max(slot.x,slot.y)-1.22);
        color *= .2+.8*smoothstep(-.05,.08,crossSlot);
        color += .21*exp(-13.0*abs(crossSlot-.09)) + .09*exp(-10.0*abs(length(slot)-1.91));
    }
    if (mm.y < -59.4) color = switchGuide(color);
    if (mm.y < -57.7 && abs(mm.x)<5.0 && abs(mm.z-8.1)<5.0 && plastic<.5) {
        float grip = 1.0-smoothstep(.93,1.08,abs(mm.x));
        color = mix(color*.48,vec3(.81,.56,.27) * (.89+.11*cos(mm.z*6.28)),grip);
    }
    if (plastic > .5 && mm.y < -57.0 && mm.z < -11. && abs(mm.x)<8.) color *= .2+.8*smoothstep(59.18,59.59,-mm.y);
    if (mm.x < -36.45 && abs(mm.z-3.7)<2.4 && abs(mm.y-3.49)<2.15)
        color *= .18+.82*smoothstep(36.75,37.,-mm.x);
    if (mm.y > -59.5 && mm.y < -58.8 && abs(mm.z-8.1) < 1.5 && abs(mm.x)>12.5 && abs(mm.x)<25.6)
        color *= .2;
    float glint = vPosition.y + .22*vPosition.x + 1.18 - 2.36*uFound;
    color += vec3(.34,.24,.14)*exp(-72.0*glint*glint);
    color += grain * (.014 + .031*plastic);
    gl_FragColor = vec4(color,1.0);
}
