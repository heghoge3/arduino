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
uniform bool uHardware;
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

// The phase wraps at 2*pi. Integer harmonics let both waves drift without a cut.
float glow(float offset, float width) {
    float t = offset / width;
    return exp2(-t*t);
}

vec3 backdrop() {
    // Screen-space light stays behind the case as it turns.
    vec2 uv = vSurface.xy * vec2(.5,-.5) + .5;
    float drift = sin(2.*uPhase);
    float swell = cos(3.*uPhase+1.2);
    float x = uv.x + .09*drift + .34*(uv.y-.26);
    float crest = .349 + .138*cos(4.37*x+.16) + .060*sin(6.31*x-.88+.85*swell);
    float d = uv.y-crest;
    float second = d+.062+.124*sin(4.4*x-.02+uPhase);
    float tail = uv.y - .55 - .15*cos(3.8*x+.6) + .05*swell;
    // Soft pools of blue-green light overlap translucent mint folds.
    vec3 light = vec3(.0,.045,.066)*glow(uv.y-.42,.36);
    light += vec3(.0,.107,.081)*glow(d,.197);
    light += vec3(.01,.220,.107)*glow(d,mix(.119,.039,smoothstep(-.05,.037,d)));
    light += vec3(.014,.115,.054)*glow(d-.019,.021);
    light += vec3(.009,.15,.104)*glow(second,mix(.097,.028,smoothstep(-.06,.047,second)));
    light += vec3(.0,.108,.10)*glow(tail,.158);
    light += vec3(.003,.070,.054)*glow(tail-.025,.047);
    float fade = smoothstep(.0,.15,uv.y)*(1.-smoothstep(.63,.985,uv.y));
    float pulse = 1.+.24*sin(3.14159*uFound);
    vec2 ground = (vSurface.xy*uExtent-vec2(-.055,uShadowY-.07))*vec2(1.85,10.);
    float shadow = .66*exp2(-1.65*dot(ground,ground));
    vec3 dark = vec3(6.,10.,18.)/255.;
    return (dark + light*(fade*pulse*(.62+.38*uReveal)))*(1.-shadow*fade);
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
    if (uBackdrop) {
        gl_FragColor = vec4(backdrop(),1.);
        return;
    }
    // A cool softbox lights the face. Mint and ice reflections follow the edges.
    vec3 n = normalize(vNormal);
    vec3 eye = vec3(.0,.0,1.);
    vec3 mm = vSurface*74.;
    vec3 mint = vec3(.43,1.,.78);
    vec3 ice = vec3(.5,.80,1.);
    float wave = .5+.5*sin(2.*uPhase+2.7*vPosition.x);
    float stripe = vPosition.x - .38*vPosition.y - (uReveal-.5)*3.2;
    if (uGlass) {
        vec2 pane = (mm.xy-vec2(.0,25.75))/vec2(24.5,12.5);
        float edge = 1.-smoothstep(.84,1.,max(abs(pane.x),abs(pane.y)));
        float slope = pane.x+.23*pane.y;
        float horizon = smoothstep(-.65,.71,pane.y+.28*pane.x);
        vec3 sky = mix(mint,ice,smoothstep(-.7,.9,pane.x));
        vec3 glass = vec3(.012,.022,.031) + sky*(.041+.113*horizon);
        glass += mint*(.021+.073*horizon)*(1.-smoothstep(-.34,-.31,slope))*(.7+.22*pane.y+.12*wave);
        glass += sky*(.085*exp(-18.*stripe*stripe) + .07*exp(-70.*abs(slope+.81))*horizon);
        gl_FragColor = vec4(glass*(.55+.45*edge),1.);
        return;
    }

    vec3 key = normalize(vec3(-.54,1.6,.76) - .95*vPosition);
    float metal = uFinish.y;
    float plastic = step(.8,uColor.r);
    float grain = hash(floor(vSurface.xy*530.0 + vSurface.z*193.0)) - .5;
    // Keep fine variations in object space so the grain follows the case during a drag.
    float layers = sin(11.0*mm.z + .28*grain);
    vec3 rgb = mix(uColor,vec3(1.01,.374,.046)*(1.+.016*layers),plastic);
    float x = vPosition.x, y = vPosition.y;
    float exposure = 1.02*(.92+.23*y+.205*key.x*x);
    vec3 edgeTint = mix(mint*mint,ice*ice,smoothstep(-.66,.66,x));
    vec3 fill = vec3(.05)+vec3(.073,.079,.085)*max(n.z,0.);
    fill += edgeTint*(.06+.075*max(n.z,0.));
    fill += vec3(.46,.46,.48)*smoothstep(.52,.79,n.z)*smoothstep(18.,20.,mm.z);
    vec3 diffuse = vec3(.92,1.,1.)*max(dot(n,key),.0)*exposure + fill;
    vec3 lighting = rgb*rgb*diffuse*(1.-.5*metal);
    float highlight = pow(max(dot(n,normalize(key+eye)),.0),mix(151.,38.,uFinish.x));
    lighting += highlight*mix(vec3(.24,.149,.088),vec3(.8,.9,1.),metal);
    vec3 r = reflect(-eye,n);
    float strip = pow(max(dot(n,normalize(vec3(-.97,.10,-.29))),.0),11.);
    float rim = pow(max(dot(n,normalize(vec3(.91,.39,-.28))),.0),7.);
    lighting += mint*mint*strip*(.73+.26*y+.18*wave) + ice*ice*rim*1.16;
    lighting += vec3(.46,.90,.89)*metal*(.043+.61*exp(-22.*pow(abs(r.y-.34),2.)));
    lighting += vec3(.16,.235,.19)*exp(-14.*stripe*stripe)*max(n.z,.0);
    float softbox = exp(-40.*abs(r.y-.75))+.82*exp(-26.*abs(r.x+.53));
    lighting += vec3(.92,1.,1.)*softbox*(.05+.48*smoothstep(-.8,.4,y));
    if (plastic > .5 && mm.z > 20.) {
        float top = max(.0,(mm.y-37.)/23.);
        float edge = max(0.,min(38.-abs(mm.x),60.-abs(mm.y)));
        float band = .61*y-.54*x-.44;
        lighting += smoothstep(20.,21.35,mm.z)*(
            vec3(.039,.069,.077)*top*top +
            edgeTint*(.008+.145*exp(-.324*edge))*smoothstep(-.76,.2,y) +
            vec3(.031,.034,.034)*exp(-6.*band*band));
    }
    // Warm bounce on the underside keeps the switch labels legible.
    if (plastic > .5 && mm.y < -58.) {
        float plate = smoothstep(58.,59.45,-mm.y);
        float spot = exp(-.001*mm.x*mm.x-.0019*(mm.z-2.)*(mm.z-2.));
        lighting += plate*(.068+.21*spot)*vec3(1.,.18,.009);
        lighting *= 1.-.62*plate*exp(-.41*abs(mm.z-18.1));
        lighting += plate*edgeTint*.29*exp(-.43*max(0.,38.-abs(mm.x)));
    }
    lighting *= mix(.725,1.,smoothstep(-.86,-.025,y));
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
    if (uHardware) {
        // The entire slide is orange. Use actual relief for the five ribs.
        float raised = smoothstep(58.12,59.08,-mm.y);
        float ridge = smoothstep(59.08,59.32,-mm.y);
        vec2 gap = vec2(3.2,4.3)-abs(mm.xz-vec2(0.,8.1));
        float clearance = min(gap.x,gap.y);
        float shade = .56 + .44*smoothstep(-.14,.84,clearance);
        color = mix(color, rgb, .57);
        color *= mix(.98*shade, .64+.52*ridge, raised);
    }
    if (mm.y > -59.5 && mm.y < -58.8 && abs(mm.z-8.1) < 1.5 && abs(mm.x)>12.5 && abs(mm.x)<25.6)
        color *= .2;
    float glint = vPosition.y + .22*vPosition.x + 1.18 - 2.36*uFound;
    color += vec3(.34,.24,.14)*exp(-72.0*glint*glint);
    color += grain * (.014 + .031*plastic);
    // The four slots share a dark interior, even during the pairing glint.
    if (mm.y < -56.8 && abs(mm.x)<8. && abs(mm.z+15.6)<2.65) {
        vec2 slot = vec2(abs(abs(mm.x)-4.4)-2.2, mm.z+15.6);
        vec2 corner = max(abs(slot)-vec2(.25,1.85), .0);
        float inside = 1.-smoothstep(.68,.78,length(corner));
        float depth = max(0., mm.y+59.56);
        vec3 shadow = vec3(.031,.022,.017) + vec3(.041,.018,.006)*smoothstep(.4,2.5,-slot.y);
        color = mix(color, shadow, inside*(1.-exp(-2.55*depth)));
    }
    // Both arrows are recessed by 0.5 mm. The upper one follows the R8.8 corner.
    if (mm.x < -35. && abs(mm.z-3.7)<2.4 && (abs(mm.y-3.49)<2.1 || abs(mm.y-48.06)<2.1)) {
        float dy = max(0., mm.y-45.6);
        float depth = mm.x+28.2+sqrt(8.8*8.8-dy*dy);
        color = mix(color, vec3(.05,.038,.03)+.06*color, smoothstep(.08,.34,depth));
    }
    gl_FragColor = vec4(color,1.0);
}
