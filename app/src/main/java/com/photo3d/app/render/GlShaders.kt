package com.photo3d.app.render

/** GLSL shader sources for [GlViewer]. */
internal object GlShaders {
    const val FOV_DEG = 34f

        val BG_VERTEX_SHADER = """
            #version 300 es
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
        """.trimIndent()

        val BG_FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            uniform vec2 uRes;
            out vec4 fragColor;
            void main() {
                vec2 p = gl_FragCoord.xy / uRes;
                float r = distance(p, vec2(0.5, 0.60));
                vec3 top = vec3(0.090, 0.100, 0.122);
                vec3 bot = vec3(0.026, 0.029, 0.037);
                vec3 col = mix(bot, top, smoothstep(0.0, 1.0, p.y));
                col *= 1.0 - 0.55 * smoothstep(0.22, 0.95, r);
                fragColor = vec4(col, 1.0);
            }
        """.trimIndent()

        val VERTEX_SHADER = """
            #version 300 es
            in vec3 aPos;
            in vec3 aNrm;
            in vec3 aCol;
            uniform mat4 uMvp;
            uniform mat3 uRot;
            uniform vec3 uOffset;
            out vec3 vN;
            out vec3 vW;
            out vec3 vCol;
            void main() {
                vec3 p = uRot * aPos + uOffset;
                vN = uRot * aNrm;
                vW = p;
                vCol = aCol;
                gl_Position = uMvp * vec4(p, 1.0);
            }
        """.trimIndent()

        val FRAGMENT_SHADER = """
            #version 300 es
            precision mediump float;
            in vec3 vN;
            in vec3 vW;
            in vec3 vCol;
            uniform vec3 uEye;
            uniform vec3 uBase;
            uniform float uRough;
            uniform float uMetal;
            uniform float uNoise;
            uniform float uUseColor;
            out vec4 fragColor;

            float hash3(vec3 p) {
                return fract(sin(dot(p, vec3(12.9898, 78.233, 37.719))) * 43758.5453);
            }

            void main() {
                vec3 n = normalize(vN);
                vec3 v = normalize(uEye - vW);
                vec3 base = mix(uBase, vCol, uUseColor);
                if (uNoise > 0.0) {
                    float h = hash3(floor(vW * 190.0));
                    float h2 = hash3(floor(vW * 55.0));
                    base *= 0.80 + 0.22 * h + 0.12 * h2;
                }

                vec3 key = normalize(vec3(-0.48, 0.74, 0.58));
                vec3 fill = normalize(vec3(0.78, 0.08, 0.42));
                vec3 rimDir = normalize(vec3(0.30, 0.42, -0.86));

                float dKey = max(dot(n, key), 0.0);
                float dFill = max(dot(n, fill), 0.0);
                float dRim = max(dot(n, rimDir), 0.0);
                vec3 amb = mix(vec3(0.17, 0.15, 0.14), vec3(0.42, 0.45, 0.50), n.y * 0.5 + 0.5);

                vec3 diffuse = base * (1.0 - uMetal * 0.85)
                    * (amb * 0.55
                        + vec3(1.00, 0.95, 0.88) * dKey * 0.86
                        + vec3(0.70, 0.80, 1.00) * dFill * 0.22);

                vec3 h = normalize(key + v);
                float shin = mix(160.0, 10.0, uRough);
                float spec = pow(max(dot(n, h), 0.0), shin) * mix(0.95, 0.12, uRough);
                vec3 f0 = mix(vec3(0.04), base, uMetal);
                float fres = pow(1.0 - max(dot(n, v), 0.0), 3.2);

                vec3 col = diffuse + f0 * (spec * (1.2 + uMetal) + dRim * 0.55 + fres * 0.35);
                fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
            }
        """.trimIndent()
}
