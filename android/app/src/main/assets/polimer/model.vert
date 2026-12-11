attribute vec3 aPosition;
attribute vec3 aNormal;
uniform mat4 uRotation;
uniform mediump vec2 uExtent;
uniform bool uBackdrop;
uniform bool uHardware;
uniform mediump float uBoot;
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
        if (uHardware && local.y < 0.0) {
            local.y += mix(-.0395, .020, smoothstep(.01,.105,uBoot));
        }
        vec3 positioned = (uRotation * vec4(local, 1.0)).xyz;
        vNormal = (uRotation * vec4(aNormal, 0.0)).xyz;
        vSurface = aPosition;
        vPosition = positioned;
        // Move the optical axis to the LCD before diving through its centre.
        vec2 centre = (uRotation * vec4(.00027,.25928,.318,1.0)).xy;
        float zoom = smoothstep(.74, 1.0, uBoot);
        vec2 scene = positioned.xy - centre * smoothstep(.71,.95,uBoot);
        float fill = max(uExtent.x / .27, uExtent.y / .135);
        gl_Position = vec4(scene * mix(1.0, fill, zoom*zoom) / uExtent, -positioned.z * .5, 1.0);
    }
}
