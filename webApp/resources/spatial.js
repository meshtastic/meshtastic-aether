// The WebXR view of the cloud. Kotlin fills the sprite and line arrays each frame (SpatialFrame's layout) and this
// draws them once per eye, additively, so the same frame reads on a dark field and over a camera image.
window.aetherSpatial = (() => {
  const SPRITE_STRIDE = 9;
  const LINE_STRIDE = 7;
  const RING_STRIDE = 10;
  // Where a 'local' reference space puts its origin: at the viewer's eyes, not the floor (SpatialLayout.EYE_METERS).
  const EYE_METERS = 1.4;

  const SPRITE_VS = `#version 300 es
uniform mat4 uProj;
uniform mat4 uView;
uniform float uDrop;
in vec2 aCorner;
in vec4 aPlace;
in vec4 aColor;
in float aCrisp;
out vec2 vCorner;
out vec4 vColor;
out float vCrisp;
void main() {
  vec4 eye = uView * vec4(aPlace.x, aPlace.y - uDrop, aPlace.z, 1.0);
  eye.xy += aCorner * aPlace.w;
  gl_Position = uProj * eye;
  vCorner = aCorner;
  vColor = aColor;
  vCrisp = aCrisp;
}`;
  const SPRITE_FS = `#version 300 es
precision mediump float;
in vec2 vCorner;
in vec4 vColor;
in float vCrisp;
out vec4 color;
void main() {
  float r = length(vCorner);
  float halo = max(0.0, 1.0 - r);
  float disc = 1.0 - smoothstep(0.8, 1.0, r);
  float a = vColor.a * mix(halo, disc, vCrisp);
  color = vec4(vColor.rgb * a, a);
}`;
  const LINE_VS = `#version 300 es
uniform mat4 uProj;
uniform mat4 uView;
uniform float uDrop;
in vec3 aPlace;
in vec4 aColor;
out vec4 vColor;
void main() {
  gl_Position = uProj * uView * vec4(aPlace.x, aPlace.y - uDrop, aPlace.z, 1.0);
  vColor = aColor;
}`;
  const LINE_FS = `#version 300 es
precision mediump float;
in vec4 vColor;
out vec4 color;
void main() {
  color = vec4(vColor.rgb * vColor.a, vColor.a);
}`;

  // A ring faces the viewer like a sprite; the fragment keeps the band its stroke width wide, box-filtered over a pixel so
  // a stroke thinner than one fades instead of breaking up, and drops every other arc for a dashed ring.
  const RING_VS = `#version 300 es
uniform mat4 uProj;
uniform mat4 uView;
uniform float uDrop;
in vec2 aCorner;
in vec4 aPlace;
in float aWidth;
in vec4 aColor;
in float aDashes;
out vec2 vMeters;
out float vRadius;
out float vWidth;
out vec4 vColor;
out float vDashes;
void main() {
  float extent = aPlace.w + aWidth;
  vec4 eye = uView * vec4(aPlace.x, aPlace.y - uDrop, aPlace.z, 1.0);
  eye.xy += aCorner * extent;
  gl_Position = uProj * eye;
  vMeters = aCorner * extent;
  vRadius = aPlace.w;
  vWidth = aWidth;
  vColor = aColor;
  vDashes = aDashes;
}`;
  const RING_FS = `#version 300 es
precision highp float;
in vec2 vMeters;
in float vRadius;
in float vWidth;
in vec4 vColor;
in float vDashes;
out vec4 color;
void main() {
  float d = length(vMeters);
  float pixel = max(fwidth(d), 1e-6);
  float x = d - vRadius;
  float band = 0.5 * vWidth;
  float cover = clamp((min(x + 0.5 * pixel, band) - max(x - 0.5 * pixel, -band)) / pixel, 0.0, 1.0);
  if (vDashes > 0.5 && fract((atan(vMeters.y, vMeters.x) / 6.2831853 + 0.5) * vDashes) > 0.5) cover = 0.0;
  float a = vColor.a * cover;
  color = vec4(vColor.rgb * a, a);
}`;

  let sprites = new Float32Array(SPRITE_STRIDE * 256);
  let lines = new Float32Array(LINE_STRIDE * 512);
  let rings = new Float32Array(RING_STRIDE * 64);
  let spriteCount = 0;
  let lineVertexCount = 0;
  let ringCount = 0;
  const background = [0, 0, 0];
  // Phone AR's controls, as the Android app's AR view has them: the camera starts dimmed so additive glows still read over
  // a bright room, and a slider sets how much of it shows, kept between sessions.
  const DEFAULT_CAMERA_BRIGHTNESS = 0.55;
  const BRIGHTNESS_KEY = 'aether.arCameraBrightness';
  const CONTROLS_IDLE_MS = 15000;
  // Material Symbols Rounded brightness_medium and brightness_empty (Apache-2.0, see NOTICE), in their 0 -960 960 960
  // box: the HUD's Brightness and BrightnessOff icons.
  const BRIGHTNESS_ICON = 'M346-160H240q-33 0-56.5-23.5T160-240v-106l-77-78q-11-12-17-26.5T60-480q0-15 6-29.5T83-536l77-78v-106q0-33 23.5-56.5T240-800h106l78-77q12-11 26.5-17t29.5-6q15 0 29.5 6t26.5 17l78 77h106q33 0 56.5 23.5T800-720v106l77 78q11 12 17 26.5t6 29.5q0 15-6 29.5T877-424l-77 78v106q0 33-23.5 56.5T720-160H614l-78 77q-12 11-26.5 17T480-60q-15 0-29.5-6T424-83l-78-77Zm34-80 100 100 100-100h140v-140l100-100-100-100v-140H580L480-820 380-720H240v140L140-480l100 100v140h140Zm100-40q83 0 141.5-58.5T680-480q0-83-58.5-141.5T480-680v400Z';
  const BRIGHTNESS_OFF_ICON = BRIGHTNESS_ICON.replace(/Zm100-40q.*$/, 'Zm100-240Z');
  // The HUD's brightness slider moves in 5% steps (POPOUT_STEPS in SliderPopout.kt).
  const BRIGHTNESS_STEP = 5;
  let session = null;
  let starting = false;
  let stopAsked = false;

  function program(gl, vs, fs) {
    const p = gl.createProgram();
    const shaders = [];
    for (const [type, source] of [[gl.VERTEX_SHADER, vs], [gl.FRAGMENT_SHADER, fs]]) {
      const s = gl.createShader(type);
      gl.shaderSource(s, source);
      gl.compileShader(s);
      if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) {
        const msg = gl.getShaderInfoLog(s);
        gl.deleteShader(s);
        shaders.forEach((sh) => gl.deleteShader(sh));
        gl.deleteProgram(p);
        throw new Error('spatial: ' + msg);
      }
      gl.attachShader(p, s);
      shaders.push(s);
    }
    gl.linkProgram(p);
    shaders.forEach((sh) => {
      gl.detachShader(p, sh);
      gl.deleteShader(sh);
    });
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) {
      const msg = gl.getProgramInfoLog(p);
      gl.deleteProgram(p);
      throw new Error('spatial: ' + msg);
    }
    return p;
  }

  function attribute(gl, prog, name, size, stride, offset, divisor) {
    const at = gl.getAttribLocation(prog, name);
    gl.enableVertexAttribArray(at);
    gl.vertexAttribPointer(at, size, gl.FLOAT, false, stride * 4, offset * 4);
    gl.vertexAttribDivisor(at, divisor);
  }

  // Compiles both programs and returns draw(proj, view, drop), which uploads the arrays as they stand.
  function renderer(gl) {
    const spriteProg = program(gl, SPRITE_VS, SPRITE_FS);
    const spriteVao = gl.createVertexArray();
    gl.bindVertexArray(spriteVao);
    const quadBuf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, quadBuf);
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
    attribute(gl, spriteProg, 'aCorner', 2, 2, 0, 0);
    const spriteBuf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, spriteBuf);
    attribute(gl, spriteProg, 'aPlace', 4, SPRITE_STRIDE, 0, 1);
    attribute(gl, spriteProg, 'aColor', 4, SPRITE_STRIDE, 4, 1);
    attribute(gl, spriteProg, 'aCrisp', 1, SPRITE_STRIDE, 8, 1);

    const ringProg = program(gl, RING_VS, RING_FS);
    const ringVao = gl.createVertexArray();
    gl.bindVertexArray(ringVao);
    gl.bindBuffer(gl.ARRAY_BUFFER, quadBuf);
    attribute(gl, ringProg, 'aCorner', 2, 2, 0, 0);
    const ringBuf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, ringBuf);
    attribute(gl, ringProg, 'aPlace', 4, RING_STRIDE, 0, 1);
    attribute(gl, ringProg, 'aWidth', 1, RING_STRIDE, 4, 1);
    attribute(gl, ringProg, 'aColor', 4, RING_STRIDE, 5, 1);
    attribute(gl, ringProg, 'aDashes', 1, RING_STRIDE, 9, 1);

    const lineProg = program(gl, LINE_VS, LINE_FS);
    const lineVao = gl.createVertexArray();
    gl.bindVertexArray(lineVao);
    const lineBuf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, lineBuf);
    attribute(gl, lineProg, 'aPlace', 3, LINE_STRIDE, 0, 0);
    attribute(gl, lineProg, 'aColor', 4, LINE_STRIDE, 3, 0);
    gl.bindVertexArray(null);

    const uniforms = (prog) => ({
      proj: gl.getUniformLocation(prog, 'uProj'),
      view: gl.getUniformLocation(prog, 'uView'),
      drop: gl.getUniformLocation(prog, 'uDrop'),
    });
    const spriteU = uniforms(spriteProg);
    const lineU = uniforms(lineProg);
    const ringU = uniforms(ringProg);

    return {
      upload() {
        gl.bindBuffer(gl.ARRAY_BUFFER, spriteBuf);
        gl.bufferData(gl.ARRAY_BUFFER, sprites.subarray(0, spriteCount * SPRITE_STRIDE), gl.DYNAMIC_DRAW);
        gl.bindBuffer(gl.ARRAY_BUFFER, lineBuf);
        gl.bufferData(gl.ARRAY_BUFFER, lines.subarray(0, lineVertexCount * LINE_STRIDE), gl.DYNAMIC_DRAW);
        gl.bindBuffer(gl.ARRAY_BUFFER, ringBuf);
        gl.bufferData(gl.ARRAY_BUFFER, rings.subarray(0, ringCount * RING_STRIDE), gl.DYNAMIC_DRAW);
      },
      draw(proj, view, drop) {
        gl.disable(gl.DEPTH_TEST);
        gl.enable(gl.BLEND);
        // Add RGB over the cleared dimming alpha without increasing fb.a, so halos never darken passthrough camera pixels.
        gl.blendFuncSeparate(gl.ONE, gl.ONE, gl.ZERO, gl.ONE);
        gl.useProgram(lineProg);
        gl.uniformMatrix4fv(lineU.proj, false, proj);
        gl.uniformMatrix4fv(lineU.view, false, view);
        gl.uniform1f(lineU.drop, drop);
        gl.bindVertexArray(lineVao);
        gl.drawArrays(gl.LINES, 0, lineVertexCount);
        gl.useProgram(ringProg);
        gl.uniformMatrix4fv(ringU.proj, false, proj);
        gl.uniformMatrix4fv(ringU.view, false, view);
        gl.uniform1f(ringU.drop, drop);
        gl.bindVertexArray(ringVao);
        gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, ringCount);
        gl.useProgram(spriteProg);
        gl.uniformMatrix4fv(spriteU.proj, false, proj);
        gl.uniformMatrix4fv(spriteU.view, false, view);
        gl.uniform1f(spriteU.drop, drop);
        gl.bindVertexArray(spriteVao);
        gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, spriteCount);
        gl.bindVertexArray(null);
      },
      dispose() {
        gl.deleteBuffer(quadBuf);
        gl.deleteBuffer(spriteBuf);
        gl.deleteBuffer(ringBuf);
        gl.deleteBuffer(lineBuf);
        gl.deleteVertexArray(spriteVao);
        gl.deleteVertexArray(ringVao);
        gl.deleteVertexArray(lineVao);
        gl.deleteProgram(spriteProg);
        gl.deleteProgram(ringProg);
        gl.deleteProgram(lineProg);
      },
    };
  }

  function savedBrightness() {
    try {
      const v = parseFloat(localStorage.getItem(BRIGHTNESS_KEY));
      if (!Number.isFinite(v)) return DEFAULT_CAMERA_BRIGHTNESS;
      // A level saved before the slider had steps lands on the nearest step, as the slider shows it.
      return Math.round(Math.min(1, Math.max(0, v)) * 100 / BRIGHTNESS_STEP) * BRIGHTNESS_STEP / 100;
    } catch (e) {
      return DEFAULT_CAMERA_BRIGHTNESS;
    }
  }

  // The DOM overlay a phone shows over its AR session: the hint at the top and the camera brightness slider at the
  // bottom. Like the HUD, a tap shows or hides them, and they hide themselves after a while untouched. The slider works
  // as the spatial bar's does (ViewLight in SpatialHud.kt): the icon blacks the camera out and back without losing the
  // level, moving the slider lifts a blackout, and only the level is remembered.
  function controls() {
    const root = document.createElement('div');
    root.style.cssText = 'position:fixed;inset:0;font:14px system-ui,sans-serif;color:#fff;' +
      'text-shadow:0 0 4px #000;user-select:none;-webkit-user-select:none;touch-action:none';
    const shown = [];
    const panel = (css) => {
      const el = document.createElement('div');
      el.style.cssText = 'position:absolute;left:0;right:0;opacity:0.8;transition:opacity 200ms;' + css;
      root.appendChild(el);
      shown.push(el);
      return el;
    };
    const hint = panel('top:0;text-align:center;' +
      'padding:calc(16px + env(safe-area-inset-top)) calc(16px + env(safe-area-inset-right)) 16px calc(16px + env(safe-area-inset-left))');
    hint.textContent = 'Move the phone slowly to look around · Back to close';
    const bottom = panel('bottom:0;display:flex;align-items:center;gap:16px;' +
      'padding:16px calc(32px + env(safe-area-inset-right)) calc(16px + env(safe-area-inset-bottom)) calc(32px + env(safe-area-inset-left))');
    const toggle = document.createElement('button');
    toggle.type = 'button';
    toggle.style.cssText = 'flex:none;width:48px;height:48px;padding:12px;border:0;border-radius:24px;' +
      'background:none;color:inherit;cursor:pointer';
    const icon = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    icon.setAttribute('viewBox', '0 -960 960 960');
    icon.setAttribute('width', '24');
    icon.setAttribute('height', '24');
    icon.setAttribute('aria-hidden', 'true');
    icon.style.display = 'block';
    const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    path.setAttribute('d', BRIGHTNESS_ICON);
    path.setAttribute('fill', '#fff');
    icon.appendChild(path);
    toggle.appendChild(icon);
    const slider = document.createElement('input');
    slider.type = 'range';
    slider.min = '0';
    slider.max = '100';
    slider.step = String(BRIGHTNESS_STEP);
    slider.setAttribute('aria-label', 'Brightness');
    slider.style.cssText = 'flex:1;min-width:0;height:48px;accent-color:#fff';
    bottom.append(toggle, slider);

    const hud = { root, brightness: savedBrightness(), off: false, open: false };
    slider.value = String(Math.round(hud.brightness * 100));
    // The light the camera shows: the level, or none while blacked out.
    hud.light = () => (hud.off ? 0 : hud.brightness);
    const showState = () => {
      const text = `${Math.round(hud.brightness * 100)} percent`;
      slider.setAttribute('aria-valuetext', hud.off ? `${text}, blacked out` : text);
      toggle.setAttribute('aria-label', hud.off ? 'Restore' : 'Black out');
      path.setAttribute('d', hud.off ? BRIGHTNESS_OFF_ICON : BRIGHTNESS_ICON);
    };
    showState();
    let timer = 0;
    const hide = () => {
      clearTimeout(timer);
      hud.open = false;
      for (const el of shown) {
        el.style.transition = 'opacity 500ms';
        el.style.opacity = '0';
        el.style.pointerEvents = 'none';
      }
    };
    hud.show = () => {
      clearTimeout(timer);
      hud.open = true;
      for (const el of shown) {
        el.style.transition = 'opacity 200ms';
        el.style.opacity = '0.8';
        el.style.pointerEvents = '';
      }
      timer = setTimeout(hide, CONTROLS_IDLE_MS);
    };
    hud.close = () => {
      clearTimeout(timer);
      root.remove();
    };
    // Touches on the overlay are for the controls, not the XR session's select.
    root.addEventListener('beforexrselect', (e) => e.preventDefault());
    root.addEventListener('click', (e) => {
      if (bottom.contains(e.target)) return;
      if (hud.open) hide(); else hud.show();
    });
    slider.addEventListener('pointerdown', () => clearTimeout(timer));
    slider.addEventListener('input', () => {
      hud.brightness = slider.value / 100;
      hud.off = false;
      showState();
    });
    toggle.addEventListener('click', () => {
      hud.off = !hud.off;
      showState();
      hud.show();
    });
    slider.addEventListener('change', () => {
      try { localStorage.setItem(BRIGHTNESS_KEY, String(hud.brightness)); } catch (e) { /* private mode */ }
      hud.show();
    });
    return hud;
  }

  // Radians clockwise from north (-z) that a viewer with orientation q faces; looking nearly straight up or down, the
  // viewer's up vector gives the heading instead.
  function headingOf(q) {
    let fx = -2 * (q.x * q.z + q.w * q.y);
    let fz = -(1 - 2 * (q.x * q.x + q.y * q.y));
    if (Math.hypot(fx, fz) < 0.2) {
      fx = 2 * (q.x * q.y - q.w * q.z);
      fz = 2 * (q.y * q.z + q.w * q.x);
    }
    return Math.atan2(fx, -fz);
  }

  async function begin(mode, onFrame, onEnd, onHeading) {
    let hud = mode === 'immersive-ar' ? controls() : null;
    const init = { optionalFeatures: ['local-floor'] };
    if (hud) {
      document.body.appendChild(hud.root);
      init.optionalFeatures.push('dom-overlay');
      init.domOverlay = { root: hud.root };
    }
    let xr;
    try {
      xr = await navigator.xr.requestSession(mode, init);
    } catch (e) {
      if (hud) hud.close();
      throw e;
    }
    session = xr;
    let gl = null;
    let scene = null;
    xr.addEventListener('end', () => {
      session = null;
      if (hud) hud.close();
      if (scene) {
        scene.dispose();
        scene = null;
      }
      if (gl) {
        gl.getExtension('WEBGL_lose_context')?.loseContext();
        gl = null;
      }
      onEnd();
    });
    // Only a phone-like view gets the controls: one that shows the page over the camera image and blends with alpha,
    // so clearing to translucent black dims the camera. A headset's passthrough keeps it at full brightness.
    if (hud && !(xr.domOverlayState && xr.environmentBlendMode === 'alpha-blend')) {
      hud.close();
      hud = null;
    }
    if (hud) hud.show();
    if (stopAsked) {
      xr.end().catch(() => {});
      return;
    }
    const canvas = document.createElement('canvas');
    gl = canvas.getContext('webgl2', { xrCompatible: true, alpha: true, antialias: true });
    await gl.makeXRCompatible();
    scene = renderer(gl);
    xr.updateRenderState({ baseLayer: new XRWebGLLayer(xr, gl) });
    let drop = 0;
    const base = await xr.requestReferenceSpace('local-floor').catch(() => {
      drop = EYE_METERS;
      return xr.requestReferenceSpace('local');
    });
    // The platform picks local-floor's horizontal origin and heading, so the scene is anchored on the first viewer pose:
    // under the viewer at floor height, with -z (north) where they face.
    let space = null;
    const passthrough = mode === 'immersive-ar';
    let tracked = false;
    const frame = (_time, xrFrame) => {
      if (!onFrame()) {
        xr.end().catch(() => {});
        return;
      }
      xr.requestAnimationFrame(frame);
      if (!space) {
        const first = xrFrame.getViewerPose(base);
        if (!first) return;
        const p = first.transform.position;
        const q = first.transform.orientation;
        let fx = -2 * (q.x * q.z + q.w * q.y);
        let fz = -(1 - 2 * (q.x * q.x + q.y * q.y));
        if (Math.hypot(fx, fz) < 0.2) {
          // Looking nearly straight up or down: fall back to the viewer's up vector for heading.
          fx = 2 * (q.x * q.y - q.w * q.z);
          fz = 2 * (q.y * q.z + q.w * q.x);
        }
        const yaw = Math.atan2(-fx, -fz);
        space = base.getOffsetReferenceSpace(new XRRigidTransform(
          { x: p.x, y: 0, z: p.z },
          { x: 0, y: Math.sin(yaw / 2), z: 0, w: Math.cos(yaw / 2) },
        ));
      }
      const pose = xrFrame.getViewerPose(space);
      // Losing the cloud brings the hint back, since it says how to find it again.
      if (hud && tracked && !pose) hud.show();
      tracked = !!pose;
      if (!pose) return;
      onHeading(headingOf(pose.transform.orientation));
      const layer = xr.renderState.baseLayer;
      gl.bindFramebuffer(gl.FRAMEBUFFER, layer.framebuffer);
      if (passthrough) gl.clearColor(0, 0, 0, hud ? 1 - hud.light() : 0); else gl.clearColor(background[0], background[1], background[2], 1);
      gl.clear(gl.COLOR_BUFFER_BIT);
      scene.upload();
      for (const view of pose.views) {
        const port = layer.getViewport(view);
        gl.viewport(port.x, port.y, port.width, port.height);
        scene.draw(view.projectionMatrix, view.transform.inverse.matrix, drop);
      }
    };
    xr.requestAnimationFrame(frame);
  }

  return {
    // Calls back with what this browser can open, AR first: 1 for immersive-ar, 2 for immersive-vr, 0 for neither.
    probe(found) {
      const xr = navigator.xr;
      if (!xr || !window.WebGL2RenderingContext) { found(0); return; }
      const can = (mode) => xr.isSessionSupported(mode).catch(() => false);
      can('immersive-ar').then((ar) => ar ? found(1) : can('immersive-vr').then((vr) => found(vr ? 2 : 0)));
    },
    // Opens a session from a click; onFrame fills the arrays before each frame and returns false to end the session,
    // onHeading takes the radians clockwise from the scene's north the viewer faces each frame, and onEnd runs when the
    // session closes. Returns false, and calls nothing, when a session is already open or opening.
    start(mode, onFrame, onEnd, onHeading) {
      if (session || starting) return false;
      starting = true;
      stopAsked = false;
      // Runs once however the attempt ends: a session can end while setup is pending and setup then still reject.
      let ended = false;
      const finish = () => {
        if (ended) return;
        ended = true;
        onEnd();
      };
      begin(mode === 1 ? 'immersive-ar' : 'immersive-vr', onFrame, finish, onHeading)
        .catch((e) => {
          console.warn('spatial: ' + e);
          // The session's own end listener clears it and finishes; with no session there is nothing to end.
          if (session) session.end(); else finish();
        })
        .finally(() => { starting = false; });
      return true;
    },
    // Ends the session now, without waiting for a frame; a start still asking for its session ends once it has one.
    stop() {
      if (session) session.end(); else if (starting) stopAsked = true;
    },
    reserve(spriteFloats, lineFloats, ringFloats) {
      if (spriteFloats > sprites.length) sprites = new Float32Array(spriteFloats);
      if (lineFloats > lines.length) lines = new Float32Array(lineFloats);
      if (ringFloats > rings.length) rings = new Float32Array(ringFloats);
    },
    // array: 0 sprites, 1 lines, 2 rings.
    put(array, index, value) {
      (array === 1 ? lines : array === 2 ? rings : sprites)[index] = value;
    },
    commit(spriteTotal, lineVertexTotal, ringTotal) {
      spriteCount = spriteTotal;
      lineVertexCount = lineVertexTotal;
      ringCount = ringTotal;
    },
    background(r, g, b) {
      background[0] = r;
      background[1] = g;
      background[2] = b;
    },
    // For a check without a headset: draws the arrays as they stand into the given WebGL2 context.
    renderer,
  };
})();
