precision mediump float;
uniform vec3 uColor;
uniform vec2 uFinish;
uniform mediump vec2 uExtent;
uniform bool uBackdrop;
uniform float uShadowY;
varying mediump vec3 vNormal;
varying mediump vec3 vSurface;
varying mediump vec3 vPosition;

void main() {
    if (uBackdrop) {
        vec2 p = vSurface.xy * uExtent;
        vec2 halo = (p - vec2(-0.09, -0.07)) * vec2(1.46, 1.02);
        float edge = 1.0 - smoothstep(0.67, 1.0, max(abs(vSurface.x), abs(vSurface.y)));
        float glow = exp(-2.2 * dot(halo, halo)) * edge;
        vec2 floor = (p - vec2(0.04, uShadowY)) * vec2(2.3, 10.0);
        float shadow = exp(-1.6 * dot(floor, floor)) * edge;
        vec3 dark = vec3(6.0, 10.0, 18.0) / 255.0;
        vec3 ambient = dark + glow * vec3(0.075, 0.130, 0.170);
        gl_FragColor = vec4(ambient * (1.0 - 0.65 * shadow), 1.0);
        return;
    }

    vec3 n = normalize(vNormal);
    vec3 keyOffset = vec3(-0.95, 1.26, 2.5) - vPosition;
    vec3 key = normalize(keyOffset);
    float keyStrength = 6.1 / dot(keyOffset, keyOffset);
    vec3 fill = normalize(vec3(0.45, -0.24, 0.85));
    vec3 rim = normalize(vec3(0.85, 0.55, -0.42));
    vec3 eye = vec3(0.0, 0.0, 1.0);
    float diffuse = 0.20 + keyStrength * max(dot(n, key), 0.0) + 0.16 * max(dot(n, fill), 0.0);
    float roughness = uFinish.x;
    float metal = uFinish.y;
    float plastic = step(0.8, uColor.r);
    vec3 rgb = mix(uColor, vec3(1.0, 0.395, 0.087), plastic);
    float texture = sin(dot(vSurface, vec3(279.0, 121.0, 227.0))) *
        sin(dot(vSurface, vec3(121.0, 302.0, -184.0)));
    vec3 base = rgb * rgb * (1.0 + plastic * texture * 0.022);
    float focus = mix(134.0, 20.0, roughness);
    float reflection = pow(max(dot(n, normalize(key + eye)), 0.0), focus);
    float softbox = 0.16 * pow(max(dot(n, normalize(fill + eye)), 0.0), 9.0);
    float edgeLight = pow(max(dot(n, rim), 0.0), 5.0);
    vec3 highlight = mix(vec3(0.17, 0.122, 0.083), vec3(0.71, 0.78, 0.89), metal);
    vec3 lighting = base * diffuse * (1.0 - 0.54 * metal) + (reflection + softbox) * highlight;
    lighting += vec3(0.16, 0.15, 0.135) * edgeLight;
    lighting *= mix(0.70, 1.0, smoothstep(-0.90, -0.23, vPosition.y));
    gl_FragColor = vec4(sqrt(clamp(lighting, 0.0, 1.0)), 1.0);
}
