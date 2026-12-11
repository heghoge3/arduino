attribute vec3 aPosition;
attribute vec3 aNormal;
uniform mat4 uRotation;
uniform mediump vec2 uExtent;
uniform bool uBackdrop;
varying mediump vec3 vNormal;
varying mediump vec3 vSurface;
varying mediump vec3 vPosition;

void main() {
    if (uBackdrop) {
        vNormal = vec3(0.0, 0.0, 1.0);
        vSurface = aPosition;
        vPosition = aPosition;
        gl_Position = vec4(aPosition.xy, 0.99, 1.0);
    } else {
        vec3 positioned = (uRotation * vec4(aPosition, 1.0)).xyz;
        vNormal = (uRotation * vec4(aNormal, 0.0)).xyz;
        vSurface = aPosition;
        vPosition = positioned;
        gl_Position = vec4(positioned.xy / uExtent, -positioned.z * 0.5, 1.0);
    }
}
