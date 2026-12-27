attribute vec3 aPosition;
attribute vec3 aNormal;
uniform mat4 uRotation;
uniform mediump vec2 uExtent;
uniform bool uBackdrop;
uniform bool uHardware;
uniform mediump float uPower;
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
        vec3 local = aPosition;
        if (uHardware) {
            local.x += mix(1.6, -1.6, uPower) / 74.0;
        }
        vec3 positioned = (uRotation * vec4(local, 1.0)).xyz;
        vNormal = (uRotation * vec4(aNormal, 0.0)).xyz;
        vSurface = aPosition;
        vPosition = positioned;
        gl_Position = vec4(positioned.xy / uExtent, -positioned.z * .5, 1.0);
    }
}
