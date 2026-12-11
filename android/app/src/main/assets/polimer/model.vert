attribute vec3 aPosition;
attribute vec3 aNormal;
uniform mat4 uRotation;
uniform vec2 uExtent;
varying vec3 vNormal;

void main() {
    vec3 positioned = (uRotation * vec4(aPosition, 1.0)).xyz;
    vNormal = (uRotation * vec4(aNormal, 0.0)).xyz;
    gl_Position = vec4(positioned.xy / uExtent, -positioned.z * 0.5, 1.0);
}
