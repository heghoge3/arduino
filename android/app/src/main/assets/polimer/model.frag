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

// Illustration in the local coordinates of the LCD. It never represents live telemetry.
vec3 display(vec2 uv) {
    vec2 p = (uv - .5) * vec2(2.0, 1.0);
    float x = p.x;
    float y = p.y;
    float d = length(p - vec2(.31, .135));
    vec3 ice = vec3(.34, .87, 1.0);
    vec3 sky = vec3(.015, .07, .13) + ice * (.48 * exp(-4.0*d) + .17 * (1.0-uv.y));
    sky += ice * stars(p * 12.0);
    sky += vec3(.84, 1.0, 1.0) * (1.0 - smoothstep(.162, .170, d));
    float tooth = .024*sin(x*39.0) + .012*sin(x*86.0) + .006*sin(x*173.0);
    float far = .04 - .15 * abs(sin(6.0*x)) + tooth;
    vec3 col = mix(sky, ice * .46, 1.0 - smoothstep(far, far+.009, y));
    float ridge = max(.243 - .98*abs(x+.21), max(.094-.78*abs(x+.65), .12-.86*abs(x-.64))) + tooth;
    float snow = smoothstep(.0, .024, ridge-y);
    float facet = step(.0, sin(18.0*x+9.0*y) + .5*sin(38.0*x-28.0*y));
    vec3 rock = mix(vec3(.02,.13,.23), ice*.45, facet * smoothstep(-.23, .21, y));
    col = mix(col, mix(vec3(.70,1.0,1.0), rock, snow), step(y, ridge));
    float nearEdge = -.30 + .16 * abs(x) + .055*sin(9.0*x) + tooth*.49;
    col = mix(col, vec3(.01,.06,.12) + ice*.7*exp(-90.0*abs(y-nearEdge)), step(y,nearEdge));
    float scan = 1.36*smoothstep(.04,.62,uReveal) - .16;
    col *= 1.0 - smoothstep(scan-.04, scan, uv.x);
    col += ice * .55 * exp(-52.0 * abs(scan-uv.x));
    return col * (.95 + .05*sin(uv.y*402.0));
}

float roundedBox(vec2 p, vec2 extent, float radius) {
    vec2 d = abs(p) - extent + radius;
    return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - radius;
}

float stroke(float d, float halfWidth) {
    return 1.0 - smoothstep(halfWidth, halfWidth+.003, abs(d));
}

// Detail in the local YZ plane follows the actual PLM1 hardware at every angle.
vec3 sideHardware(vec3 color) {
    vec2 port = vSurface.yz - vec2(.4975,-.015);
    float seal = roundedBox(port,vec2(.105,.059),.034);
    if (seal < .018) {
        color *= .48 + .52*smoothstep(.0,.017,seal);
        if (vSurface.x > .521 && seal < .0) {
            float edge = stroke(seal+.009,.0015);
            float lip = roundedBox(port+vec2(.074,0.0), vec2(.008,.025), .007);
            float socket = roundedBox(port-vec2(.012,0.0), vec2(.044,.018), .017);
            color = vec3(.105,.13,.16) + .045*sin(port.y*45.0);
            color += edge * (.17 + .09*sin(port.x*28.0));
            color += .37*stroke(socket,.0015);
            color += .14*stroke(lip,.001) - .08*step(lip,0.0);
        }
    }
    vec2 knob = vSurface.yz - vec2(-.2305,.1495);
    float slot = roundedBox(knob + vec2(.013,0.0), vec2(.066,.038), .03);
    if (slot < .02) {
        color *= .42+.58*smoothstep(.0,.02,slot);
        if (vSurface.x < .504 && slot < .0) {
            color = vec3(.034,.042,.054) + .19*stroke(slot+.005,.001);
        } else if (vSurface.x > .534) {
            float cap = roundedBox(knob,vec2(.034,.033),.009);
            float ridges = cos(410.0*knob.x) * (1.0-smoothstep(.018,.026,abs(knob.y)));
            color = vec3(.19,.22,.25) + .095*ridges + .2*stroke(cap+.004,.001);
            color += vec3(.55,.79,.92)*stroke(knob.x-.023,.001)*step(abs(knob.y),.016);
        }
    }
    // Guide alongside the switch, clear of the engraved ВКЛ / ВЫКЛ legends.
    vec2 arrow = knob - vec2(.0,-.116);
    float pulse = .5-.5*cos(31.0*uPhase);
    float tip = .044+.033*pulse;
    float chevron = abs(arrow.x-tip+abs(arrow.y)) + max(abs(arrow.y)-.032,0.0)*3.0;
    float shaft = roundedBox(arrow-vec2(.5*tip-.025,0.0),vec2(.5*tip+.025,.004),.004);
    float ink = min(shaft,chevron-.005);
    float guide = uGuide * smoothstep(.5,.95,uGuide);
    color *= 1.0 - guide*.52*exp(-65.0*abs(ink));
    color = mix(color,vec3(.85,.98,1.0),guide*(1.0-smoothstep(.0,.004,ink)));
    return color;
}

void main() {
    vec3 blue = vec3(.15,.66,1.0);
    if (uBackdrop) {
        vec2 p = vSurface.xy * uExtent;
        float fade = 1.0 - smoothstep(.72, 1.0, max(abs(vSurface.x), abs(vSurface.y)));
        float halo = exp(-2.9 * dot(p,p));
        vec2 ground = (p - vec2(-.08, uShadowY-.10)) * vec2(1.7, 10.0);
        float shadow = exp(-1.6 * dot(ground, ground));
        vec3 dark = vec3(6.0, 10.0, 18.0) / 255.0;
        vec3 light = halo * vec3(.065,.24,.39);
        // A slow, seamless orbit gives the two layers different apparent depths.
        vec2 drift = vec2(sin(uPhase), cos(uPhase));
        vec2 q = p + .08 * drift;
        float dust = stars(q * 22.0);
        float bright = stars((p + .18 * drift.yx) * 11.0);
        float band = q.y - .62*q.x + .21*sin(3.0*q.x + drift.x);
        light += vec3(.07,.08,.23) * exp(-6.0*band*band) * (.44+.22*sin(8.0*q.x));
        light += vec3(.56,.78,1.0) * (.48*dust + .9*bright);
        light += blue * .055 * exp(-.28*dot(ground,ground));
        gl_FragColor = vec4((dark + light * fade) * (1.0 - .88*shadow*fade), 1.0);
        return;
    }

    vec3 n = normalize(vNormal);
    vec3 eye = vec3(0.0, 0.0, 1.0);
    float sweep = (uReveal-.50)*3.2;
    float stripe = vPosition.x - .38*vPosition.y - sweep;
    if (uGlass) {
        vec2 uv = (vSurface.xy-vec2(.00027,.25928))/vec2(.6801,.3482) + .5;
        vec3 oled = display(uv);
        float reflection = .085*exp(-15.0*stripe*stripe) + .07*pow(1.0-abs(n.z),2.0);
        gl_FragColor = vec4(oled + reflection, 1.0);
        return;
    }
    vec3 key = normalize(vec3(.64, 1.16, 1.42) - .68*vPosition);
    float metal = uFinish.y;
    float plastic = step(.8, uColor.r);
    float grain = hash(floor(vSurface.xy*530.0 + vSurface.z*193.0)) - .5;
    vec3 rgb = mix(uColor, vec3(1.0,.366,.046), plastic);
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
    // Contact shadows at the bezel, screw seats and side switches in PLM1 coordinates.
    vec2 face = vSurface.xy - vec2(.00027,-.05297);
    vec2 lcd = face - vec2(0.0,.31225);
    float screws = min(length(abs(face)-vec2(.391,.712))-.042,
                       length(abs(lcd)-vec2(.346,.265))-.027);
    float bezel = length(max(abs(lcd)-vec2(.345,.166),vec2(.0)))-.027;
    float seat = min(screws,bezel);
    if (vSurface.z > .30) {
        lighting *= mix(.38,1.0,smoothstep(.0,.012,seat)*plastic + (1.0-plastic));
        if (metal > .24 && metal < .28) {
            lighting *= .24 + .74*smoothstep(-.009,.0,screws);
            lighting += .17*exp(-490.0*abs(screws+.003));
        }
    }
    if (vSurface.x < -.49) {
        vec2 cap = vec2(abs(vSurface.y+.357)-.1615,vSurface.z-.138);
        float dist = length(cap);
        lighting *= mix(.15,1.0,smoothstep(.121,.167,dist)*plastic + (1.0-plastic));
        if (metal > .6) {
            float polish = .5+.5*cos(2.0*atan(cap.x,cap.y+.00001)+1.2);
            lighting += vec3(.64,.74,.84) * (polish*.48 + .55*exp(-400.0*abs(dist-.122)));
            lighting *= .39 + .61*smoothstep(.076,.082,dist);
        }
    }
    vec3 color = sqrt(clamp(lighting,0.0,1.0));
    if (vSurface.x > .425) color = sideHardware(color);
    color += grain * (.016 + .022*plastic);
    gl_FragColor = vec4(color,1.0);
}
