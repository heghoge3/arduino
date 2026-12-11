precision mediump float;
uniform vec3 uColor;
uniform vec2 uFinish;
varying vec3 vNormal;

void main() {
    vec3 n = normalize(vNormal);
    vec3 key = normalize(vec3(-0.55, 0.80, 0.66));
    vec3 fill = normalize(vec3(0.65, -0.10, 0.75));
    vec3 rim = normalize(vec3(0.45, 0.62, -0.60));
    vec3 view = vec3(0.0, 0.0, 1.0);
    float diffuse = 0.27 + 0.64 * max(dot(n, key), 0.0) + 0.25 * max(dot(n, fill), 0.0);
    float gloss = mix(74.0, 12.0, uFinish.x);
    float reflection = pow(max(dot(n, normalize(key + view)), 0.0), gloss);
    float softbox = 0.23 * pow(max(dot(n, normalize(fill + view)), 0.0), 8.0);
    vec3 linearColor = uColor * uColor;
    vec3 reflectColor = mix(vec3(0.17), linearColor + 0.11, uFinish.y);
    vec3 lighting = linearColor * diffuse * (1.0 - 0.40 * uFinish.y) + (reflection + softbox) * reflectColor;
    lighting += vec3(0.14, 0.10, 0.076) * pow(max(dot(n, rim), 0.0), 5.0);
    gl_FragColor = vec4(sqrt(clamp(lighting, 0.0, 1.0)), 1.0);
}
