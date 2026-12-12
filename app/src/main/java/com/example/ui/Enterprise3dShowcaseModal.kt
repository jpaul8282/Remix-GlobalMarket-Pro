package com.example.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.*
import org.json.JSONObject

private enum class SceneCameraPreset(val jsKey: String, val label: String) {
    OVERVIEW("overview", "Command Hub"),
    TERMINAL("terminal", "POS Hardware"),
    SETTLEMENT("settlement", "FX Orbit")
}

@Composable
fun Enterprise3dShowcaseModal(
    viewModel: GlobalMarketViewModel,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.92f)
                .testTag("enterprise_3d_modal"),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0A1224)),
            border = BorderStroke(1.5.dp, CleanBorder),
            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
        ) {
            Enterprise3dShowcaseContent(
                viewModel = viewModel,
                onDismiss = onDismiss
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun Enterprise3dShowcaseContent(
    viewModel: GlobalMarketViewModel,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedCurrency by viewModel.selectedCurrency.collectAsStateWithLifecycle()
    val liveRateMap by viewModel.liveRateMap.collectAsStateWithLifecycle()
    val amountUsd by viewModel.amountUsd.collectAsStateWithLifecycle()
    val selectedRail by viewModel.selectedPaymentRail.collectAsStateWithLifecycle()
    val cartItems by viewModel.terminalCartItems.collectAsStateWithLifecycle()
    val totalSalesCount by viewModel.totalSalesCount.collectAsStateWithLifecycle()

    var cameraPreset by remember { mutableStateOf(SceneCameraPreset.OVERVIEW) }
    var autoRotate by remember { mutableStateOf(true) }
    var dockExpanded by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isPageReady by remember { mutableStateOf(false) }

    val effectiveAmountUsd = amountUsd.toDoubleOrNull() ?: 49.99
    val rate = liveRateMap[selectedCurrency.code] ?: selectedCurrency.exchangeRate
    val convertedTotal = effectiveAmountUsd * rate
    val railName = selectedRail?.name ?: "Card Rail"
    val skuCount = cartItems.sumOf { it.quantity }

    val sceneHtml = remember { buildSelfContainedEnterprise3dHtml() }

    LaunchedEffect(
        isPageReady,
        selectedCurrency.code,
        convertedTotal,
        railName,
        skuCount,
        totalSalesCount,
        cameraPreset,
        autoRotate
    ) {
        if (isPageReady) {
            val payload = JSONObject().apply {
                put("currency", selectedCurrency.code)
                put("symbol", selectedCurrency.symbol)
                put("convertedAmount", String.format(java.util.Locale.US, "%.2f", convertedTotal))
                put("rail", railName)
                put("skuCount", skuCount)
                put("salesCount", totalSalesCount)
                put("preset", cameraPreset.jsKey)
                put("autoRotate", autoRotate)
            }.toString()
            webViewRef?.evaluateJavascript("window.updateEnterpriseScene($payload);", null)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Primary Full-Viewport WebGL2 3D Canvas (zero external CDN URLs)
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    settings.apply {
                        javaScriptEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        domStorageEnabled = false
                        useWideViewPort = true
                        loadWithOverviewMode = true
                    }
                    setBackgroundColor(android.graphics.Color.parseColor("#0A1224"))
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            isPageReady = true
                        }
                    }
                    loadDataWithBaseURL(
                        "https://appassets.androidplatform.net/",
                        sceneHtml,
                        "text/html",
                        "utf-8",
                        null
                    )
                    webViewRef = this
                }
            },
            onRelease = { view ->
                view.destroy()
            },
            modifier = Modifier
                .fillMaxSize()
                .testTag("enterprise_3d_webview")
        )

        // Minimal Top Overlay Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xCC0F172A),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ViewInAr,
                        contentDescription = "3D Enterprise Command",
                        tint = Color(0xFF60A5FA),
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "3D Settlement Twin",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "${selectedCurrency.code} ${selectedCurrency.symbol}${String.format(java.util.Locale.US, "%.2f", convertedTotal)} • $railName",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF93C5FD),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            FilledIconButton(
                onClick = onDismiss,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = Color(0xCC0F172A),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("scene_3d_close_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close 3D Scene"
                )
            }
        }

        // Compact Collapsible Control Dock (kept compact at bottom)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(12.dp)
                .testTag("scene_3d_control_dock"),
            shape = RoundedCornerShape(18.dp),
            color = Color(0xDC0F172A),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f))
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Drag to orbit • Pinch/scroll to zoom • $skuCount SKU(s)",
                        fontSize = 11.sp,
                        color = Color(0xFFCBD5E1),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { autoRotate = !autoRotate },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 40.dp)
                                .testTag("scene_3d_spin_toggle")
                        ) {
                            Icon(
                                imageVector = if (autoRotate) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (autoRotate) "Pause Orbit" else "Resume Orbit",
                                tint = Color(0xFF60A5FA)
                            )
                        }
                        IconButton(
                            onClick = { dockExpanded = !dockExpanded },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 40.dp)
                        ) {
                            Icon(
                                imageVector = if (dockExpanded) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                                contentDescription = "Toggle Controls",
                                tint = Color.White
                            )
                        }
                    }
                }

                if (dockExpanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SceneCameraPreset.values().forEach { preset ->
                            val selected = preset == cameraPreset
                            FilterChip(
                                selected = selected,
                                onClick = { cameraPreset = preset },
                                label = {
                                    Text(
                                        text = preset.label,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 40.dp)
                                    .testTag("scene_3d_preset_${preset.jsKey}")
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildSelfContainedEnterprise3dHtml(): String = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
<style>
  html, body {
    margin: 0; padding: 0; width: 100%; height: 100%; overflow: hidden;
    background: radial-gradient(circle at 50% 35%, #162447 0%, #0a1224 72%, #050914 100%);
    touch-action: none;
    font-family: -apple-system, BlinkMacSystemFont, sans-serif;
  }
  canvas { display: block; width: 100%; height: 100%; }
  #hud {
    position: absolute; top: 82px; left: 16px;
    color: rgba(226, 232, 240, 0.82); font-size: 11px; letter-spacing: 0.4px;
    pointer-events: none; text-shadow: 0 1px 4px rgba(0,0,0,0.6);
  }
</style>
</head>
<body>
<canvas id="glcanvas"></canvas>
<div id="hud">WEBGL STUDIO ENGINE • ACES FILMIC</div>
<script>
(function() {
  const canvas = document.getElementById('glcanvas');
  const hud = document.getElementById('hud');
  const gl = canvas.getContext('webgl', { antialias: true, alpha: true });
  if (!gl) {
    hud.textContent = 'WebGL unavailable on this renderer';
    return;
  }

  // Minimal 4x4 matrix math (no CDN dependencies)
  function mat4Identity() {
    return new Float32Array([1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1]);
  }
  function mat4Mul(a, b) {
    const out = new Float32Array(16);
    for (let c = 0; c < 4; c++) {
      for (let r = 0; r < 4; r++) {
        out[c*4+r] = a[0*4+r]*b[c*4+0] + a[1*4+r]*b[c*4+1] + a[2*4+r]*b[c*4+2] + a[3*4+r]*b[c*4+3];
      }
    }
    return out;
  }
  function mat4Perspective(fovy, aspect, near, far) {
    const f = 1.0 / Math.tan(fovy / 2);
    const nf = 1 / (near - far);
    return new Float32Array([
      f/aspect, 0, 0, 0,
      0, f, 0, 0,
      0, 0, (far+near)*nf, -1,
      0, 0, (2*far*near)*nf, 0
    ]);
  }
  function mat4LookAt(eye, target, up) {
    let zx = eye[0]-target[0], zy = eye[1]-target[1], zz = eye[2]-target[2];
    let len = Math.hypot(zx, zy, zz) || 1; zx/=len; zy/=len; zz/=len;
    let xx = up[1]*zz - up[2]*zy, xy = up[2]*zx - up[0]*zz, xz = up[0]*zy - up[1]*zx;
    len = Math.hypot(xx, xy, xz) || 1; xx/=len; xy/=len; xz/=len;
    let yx = zy*xz - zz*xy, yy = zz*xx - zx*xz, yz = zx*xy - zy*xx;
    return new Float32Array([
      xx, yx, zx, 0,
      xy, yy, zy, 0,
      xz, yz, zz, 0,
      -(xx*eye[0]+xy*eye[1]+xz*eye[2]), -(yx*eye[0]+yy*eye[1]+yz*eye[2]), -(zx*eye[0]+zy*eye[1]+zz*eye[2]), 1
    ]);
  }
  function mat4TRS(t, rx, ry, rz, s) {
    const cx = Math.cos(rx), sx = Math.sin(rx);
    const cy = Math.cos(ry), sy = Math.sin(ry);
    const cz = Math.cos(rz), sz = Math.sin(rz);
    const m00 = cy*cz*s[0], m01 = cy*sz*s[0], m02 = -sy*s[0];
    const m10 = (sx*sy*cz - cx*sz)*s[1], m11 = (sx*sy*sz + cx*cz)*s[1], m12 = sx*cy*s[1];
    const m20 = (cx*sy*cz + sx*sz)*s[2], m21 = (cx*sy*sz - sx*cz)*s[2], m22 = cx*cy*s[2];
    return new Float32Array([
      m00, m01, m02, 0,
      m10, m11, m12, 0,
      m20, m21, m22, 0,
      t[0], t[1], t[2], 1
    ]);
  }

  const vsSource = `
    attribute vec3 aPos;
    attribute vec3 aNorm;
    uniform mat4 uProj;
    uniform mat4 uView;
    uniform mat4 uModel;
    varying vec3 vNorm;
    varying vec3 vWorldPos;
    void main() {
      vec4 wp = uModel * vec4(aPos, 1.0);
      vWorldPos = wp.xyz;
      vNorm = normalize(mat3(uModel) * aNorm);
      gl_Position = uProj * uView * wp;
    }
  `;
  const fsSource = `
    precision mediump float;
    varying vec3 vNorm;
    varying vec3 vWorldPos;
    uniform vec3 uColor;
    uniform vec3 uEmissive;
    uniform float uMetallic;
    uniform float uRoughness;
    uniform vec3 uCamPos;

    vec3 acesFilm(vec3 x) {
      float a = 2.51; float b = 0.03; float c = 2.43; float d = 0.59; float e = 0.14;
      return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
    }

    void main() {
      vec3 N = normalize(vNorm);
      vec3 V = normalize(uCamPos - vWorldPos);
      // Warm directional key light + cool rim/hemisphere ambient
      vec3 keyDir = normalize(vec3(3.5, 5.2, 4.0));
      vec3 fillDir = normalize(vec3(-4.0, 2.0, -3.0));
      float diffKey = max(dot(N, keyDir), 0.0);
      float diffFill = max(dot(N, fillDir), 0.0);
      vec3 H = normalize(keyDir + V);
      float specPow = mix(96.0, 12.0, uRoughness);
      float spec = pow(max(dot(N, H), 0.0), specPow) * mix(0.25, 1.25, uMetallic);
      float fresnel = pow(1.0 - max(dot(N, V), 0.0), 3.0) * 0.35;

      vec3 hemi = mix(vec3(0.08, 0.12, 0.22), vec3(0.32, 0.48, 0.78), 0.5 + 0.5 * N.y);
      vec3 lit = hemi * uColor * 0.55
               + vec3(1.0, 0.96, 0.90) * uColor * diffKey * 1.15
               + vec3(0.42, 0.68, 1.0) * uColor * diffFill * 0.40
               + vec3(0.92, 0.96, 1.0) * spec
               + vec3(0.36, 0.72, 1.0) * fresnel
               + uEmissive;

      vec3 toneMapped = acesFilm(lit);
      vec3 gamma = pow(toneMapped, vec3(1.0 / 2.2));
      gl_FragColor = vec4(gamma, 1.0);
    }
  `;

  function compileShader(type, src) {
    const s = gl.createShader(type);
    gl.shaderSource(s, src);
    gl.compileShader(s);
    return s;
  }
  const prog = gl.createProgram();
  gl.attachShader(prog, compileShader(gl.VERTEX_SHADER, vsSource));
  gl.attachShader(prog, compileShader(gl.FRAGMENT_SHADER, fsSource));
  gl.linkProgram(prog);
  gl.useProgram(prog);

  const aPos = gl.getAttribLocation(prog, 'aPos');
  const aNorm = gl.getAttribLocation(prog, 'aNorm');
  const uProj = gl.getUniformLocation(prog, 'uProj');
  const uView = gl.getUniformLocation(prog, 'uView');
  const uModel = gl.getUniformLocation(prog, 'uModel');
  const uColor = gl.getUniformLocation(prog, 'uColor');
  const uEmissive = gl.getUniformLocation(prog, 'uEmissive');
  const uMetallic = gl.getUniformLocation(prog, 'uMetallic');
  const uRoughness = gl.getUniformLocation(prog, 'uRoughness');
  const uCamPos = gl.getUniformLocation(prog, 'uCamPos');

  function createBoxGeometry() {
    const p = [
      // +Z
      -0.5,-0.5,0.5,  0.5,-0.5,0.5,  0.5,0.5,0.5,  -0.5,-0.5,0.5,  0.5,0.5,0.5,  -0.5,0.5,0.5,
      // -Z
      0.5,-0.5,-0.5, -0.5,-0.5,-0.5, -0.5,0.5,-0.5, 0.5,-0.5,-0.5, -0.5,0.5,-0.5, 0.5,0.5,-0.5,
      // +Y
      -0.5,0.5,0.5,  0.5,0.5,0.5,  0.5,0.5,-0.5, -0.5,0.5,0.5,  0.5,0.5,-0.5, -0.5,0.5,-0.5,
      // -Y
      -0.5,-0.5,-0.5, 0.5,-0.5,-0.5, 0.5,-0.5,0.5, -0.5,-0.5,-0.5, 0.5,-0.5,0.5, -0.5,-0.5,0.5,
      // +X
      0.5,-0.5,0.5,  0.5,-0.5,-0.5, 0.5,0.5,-0.5, 0.5,-0.5,0.5,  0.5,0.5,-0.5, 0.5,0.5,0.5,
      // -X
      -0.5,-0.5,-0.5,-0.5,-0.5,0.5, -0.5,0.5,0.5, -0.5,-0.5,-0.5,-0.5,0.5,0.5, -0.5,0.5,-0.5
    ];
    const n = [
      0,0,1, 0,0,1, 0,0,1, 0,0,1, 0,0,1, 0,0,1,
      0,0,-1, 0,0,-1, 0,0,-1, 0,0,-1, 0,0,-1, 0,0,-1,
      0,1,0, 0,1,0, 0,1,0, 0,1,0, 0,1,0, 0,1,0,
      0,-1,0, 0,-1,0, 0,-1,0, 0,-1,0, 0,-1,0, 0,-1,0,
      1,0,0, 1,0,0, 1,0,0, 1,0,0, 1,0,0, 1,0,0,
      -1,0,0, -1,0,0, -1,0,0, -1,0,0, -1,0,0, -1,0,0
    ];
    return makeMesh(p, n);
  }

  function createSphereGeometry(latBands, lonBands) {
    const pos = [], norm = [];
    const pts = [];
    for (let lat = 0; lat <= latBands; lat++) {
      const th = lat * Math.PI / latBands;
      const sinTh = Math.sin(th), cosTh = Math.cos(th);
      for (let lon = 0; lon <= lonBands; lon++) {
        const ph = lon * 2 * Math.PI / lonBands;
        const x = Math.cos(ph) * sinTh, y = cosTh, z = Math.sin(ph) * sinTh;
        pts.push([x, y, z]);
      }
    }
    const stride = lonBands + 1;
    for (let lat = 0; lat < latBands; lat++) {
      for (let lon = 0; lon < lonBands; lon++) {
        const i0 = lat * stride + lon;
        const i1 = i0 + stride;
        const a = pts[i0], b = pts[i1], c = pts[i0+1], d = pts[i1+1];
        pos.push(...a, ...b, ...c, ...b, ...d, ...c);
        norm.push(...a, ...b, ...c, ...b, ...d, ...c);
      }
    }
    return makeMesh(pos, norm);
  }

  function createTorusGeometry(R, r, segs, sides) {
    const pos = [], norm = [];
    function pt(u, v) {
      const cu = Math.cos(u), su = Math.sin(u), cv = Math.cos(v), sv = Math.sin(v);
      const px = (R + r*cv)*cu, py = r*sv, pz = (R + r*cv)*su;
      const nx = cv*cu, ny = sv, nz = cv*su;
      return { p: [px, py, pz], n: [nx, ny, nz] };
    }
    for (let i = 0; i < segs; i++) {
      const u0 = i / segs * Math.PI * 2, u1 = (i+1) / segs * Math.PI * 2;
      for (let j = 0; j < sides; j++) {
        const v0 = j / sides * Math.PI * 2, v1 = (j+1) / sides * Math.PI * 2;
        const a = pt(u0, v0), b = pt(u1, v0), c = pt(u0, v1), d = pt(u1, v1);
        pos.push(...a.p, ...b.p, ...c.p, ...b.p, ...d.p, ...c.p);
        norm.push(...a.n, ...b.n, ...c.n, ...b.n, ...d.n, ...c.n);
      }
    }
    return makeMesh(pos, norm);
  }

  function makeMesh(positions, normals) {
    const pBuf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, pBuf);
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(positions), gl.STATIC_DRAW);
    const nBuf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, nBuf);
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(normals), gl.STATIC_DRAW);
    return { pBuf, nBuf, count: positions.length / 3 };
  }

  const boxMesh = createBoxGeometry();
  const sphereMesh = createSphereGeometry(18, 28);
  const ringMesh = createTorusGeometry(1.0, 0.03, 44, 10);

  function drawMesh(mesh, modelMat, color, emissive, metallic, roughness) {
    gl.bindBuffer(gl.ARRAY_BUFFER, mesh.pBuf);
    gl.vertexAttribPointer(aPos, 3, gl.FLOAT, false, 0, 0);
    gl.enableVertexAttribArray(aPos);
    gl.bindBuffer(gl.ARRAY_BUFFER, mesh.nBuf);
    gl.vertexAttribPointer(aNorm, 3, gl.FLOAT, false, 0, 0);
    gl.enableVertexAttribArray(aNorm);

    gl.uniformMatrix4fv(uModel, false, modelMat);
    gl.uniform3fv(uColor, color);
    gl.uniform3fv(uEmissive, emissive);
    gl.uniform1f(uMetallic, metallic);
    gl.uniform1f(uRoughness, roughness);
    gl.drawArrays(gl.TRIANGLES, 0, mesh.count);
  }

  // Interactive State & Damped Orbit Controls
  const state = {
    yaw: 0.45, targetYaw: 0.45,
    pitch: 0.32, targetPitch: 0.32,
    dist: 5.4, targetDist: 5.4,
    targetX: 0.0, desiredTargetX: 0.0,
    autoRotate: true,
    currency: 'EUR',
    salesCount: 0,
    skuCount: 0
  };

  window.updateEnterpriseScene = function(cfg) {
    if (!cfg) return;
    state.autoRotate = cfg.autoRotate !== false;
    state.currency = cfg.currency || 'EUR';
    state.salesCount = cfg.salesCount || 0;
    state.skuCount = cfg.skuCount || 0;
    if (cfg.preset === 'terminal') {
      state.desiredTargetX = -1.05; state.targetDist = 3.6; state.targetPitch = 0.28;
    } else if (cfg.preset === 'settlement') {
      state.desiredTargetX = 1.15; state.targetDist = 3.9; state.targetPitch = 0.24;
    } else {
      state.desiredTargetX = 0.0; state.targetDist = 5.4; state.targetPitch = 0.32;
    }
    hud.textContent = (cfg.currency || 'EUR') + ' ' + (cfg.convertedAmount || '0.00') + ' • ' + (cfg.rail || 'Card Rail');
  };

  let dragging = false, lastX = 0, lastY = 0, lastPinch = 0;
  canvas.addEventListener('pointerdown', (e) => { dragging = true; lastX = e.clientX; lastY = e.clientY; });
  window.addEventListener('pointerup', () => { dragging = false; });
  canvas.addEventListener('pointermove', (e) => {
    if (!dragging) return;
    const dx = e.clientX - lastX, dy = e.clientY - lastY;
    lastX = e.clientX; lastY = e.clientY;
    state.targetYaw -= dx * 0.009;
    state.targetPitch = Math.max(-0.4, Math.min(1.15, state.targetPitch + dy * 0.007));
  });
  canvas.addEventListener('touchmove', (e) => {
    if (e.touches.length === 2) {
      const d = Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY);
      if (lastPinch > 0) {
        state.targetDist = Math.max(2.6, Math.min(8.5, state.targetDist - (d - lastPinch) * 0.015));
      }
      lastPinch = d;
    }
  }, { passive: true });
  canvas.addEventListener('touchend', () => { lastPinch = 0; });

  function resize() {
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const w = Math.floor(canvas.clientWidth * dpr);
    const h = Math.floor(canvas.clientHeight * dpr);
    if (canvas.width !== w || canvas.height !== h) {
      canvas.width = w; canvas.height = h;
    }
    gl.viewport(0, 0, canvas.width, canvas.height);
  }

  let prevTime = performance.now();
  function frame(now) {
    const dt = Math.min(0.05, (now - prevTime) / 1000);
    prevTime = now;
    const t = now * 0.001;
    resize();

    if (state.autoRotate && !dragging) {
      state.targetYaw += dt * 0.34;
    }
    const damp = 1 - Math.exp(-8.0 * dt);
    state.yaw += (state.targetYaw - state.yaw) * damp;
    state.pitch += (state.targetPitch - state.pitch) * damp;
    state.dist += (state.targetDist - state.dist) * damp;
    state.targetX += (state.desiredTargetX - state.targetX) * damp;

    const camX = state.targetX + state.dist * Math.cos(state.pitch) * Math.sin(state.yaw);
    const camY = 0.25 + state.dist * Math.sin(state.pitch);
    const camZ = state.dist * Math.cos(state.pitch) * Math.cos(state.yaw);

    const aspect = canvas.width / Math.max(1, canvas.height);
    const proj = mat4Perspective(Math.PI / 4, aspect, 0.1, 40.0);
    const view = mat4LookAt([camX, camY, camZ], [state.targetX, 0.1, 0], [0, 1, 0]);
    gl.uniformMatrix4fv(uProj, false, proj);
    gl.uniformMatrix4fv(uView, false, view);
    gl.uniform3fv(uCamPos, [camX, camY, camZ]);

    gl.enable(gl.DEPTH_TEST);
    gl.clearColor(0.039, 0.071, 0.141, 1.0);
    gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);

    // 1. Studio Ground Pedestal Disc + Outer Rim
    drawMesh(boxMesh, mat4TRS([0, -1.05, 0], 0, 0, 0, [5.2, 0.08, 3.0]), [0.10, 0.15, 0.26], [0,0,0], 0.5, 0.45);
    drawMesh(ringMesh, mat4TRS([0, -0.98, 0], 0, t*0.2, 0, [2.35, 0.4, 2.35]), [0.23, 0.51, 0.96], [0.05, 0.14, 0.35], 0.85, 0.22);

    // 2. Multi-Part 3D POS Hardware Terminal (Left Platform)
    const tx = -1.05;
    const bob = Math.sin(t * 1.4) * 0.04;
    // Aluminum base stand
    drawMesh(boxMesh, mat4TRS([tx, -0.82, 0], 0, 0.2, 0, [0.95, 0.36, 0.85]), [0.22, 0.27, 0.35], [0,0,0], 0.85, 0.28);
    // Main angled terminal body
    drawMesh(boxMesh, mat4TRS([tx, -0.05 + bob, 0], -0.28, 0.2, 0, [1.02, 1.52, 0.28]), [0.15, 0.20, 0.31], [0.01,0.02,0.05], 0.72, 0.32);
    // Glowing OLED Display Face
    drawMesh(boxMesh, mat4TRS([tx + 0.02, 0.18 + bob, 0.11], -0.28, 0.2, 0, [0.84, 0.78, 0.08]), [0.08, 0.32, 0.65], [0.08, 0.32, 0.68], 0.25, 0.12);
    // Contactless NFC Reader Dome on top
    drawMesh(sphereMesh, mat4TRS([tx + 0.06, 0.74 + bob, -0.15], 0, 0, 0, [0.28, 0.12, 0.16]), [0.20, 0.82, 0.58], [0.06, 0.38, 0.24], 0.4, 0.2);
    // Tactile keypad cluster (3x3 keys)
    for (let r = 0; r < 3; r++) {
      for (let c = 0; c < 3; c++) {
        drawMesh(
          boxMesh,
          mat4TRS([tx - 0.20 + c*0.20, -0.34 - r*0.14 + bob, 0.21 + r*0.04], -0.28, 0.2, 0, [0.14, 0.09, 0.06]),
          [0.75, 0.82, 0.92], [0.02,0.04,0.08], 0.35, 0.4
        );
      }
    }

    // 3. Global Settlement Sphere & Orbiting Currency Nodes (Right Platform)
    const gx = 1.15;
    drawMesh(sphereMesh, mat4TRS([gx, 0.15, 0], 0, t * 0.45, 0, [0.76, 0.76, 0.76]), [0.12, 0.35, 0.78], [0.04, 0.12, 0.28], 0.65, 0.25);
    // Equatorial & inclined payment rail rings
    drawMesh(ringMesh, mat4TRS([gx, 0.15, 0], 0.38, t * 0.6, 0.22, [1.22, 1.22, 1.22]), [0.38, 0.65, 0.98], [0.08, 0.22, 0.48], 0.9, 0.18);
    drawMesh(ringMesh, mat4TRS([gx, 0.15, 0], -0.52, -t * 0.45, -0.35, [1.45, 1.45, 1.45]), [0.22, 0.85, 0.62], [0.04, 0.26, 0.18], 0.9, 0.20);

    // 5 Orbiting Settlement Currency Satellites
    const nodeColors = [
      [0.38, 0.72, 1.0], [0.24, 0.86, 0.58], [0.98, 0.75, 0.22], [0.75, 0.52, 0.98], [0.98, 0.45, 0.55]
    ];
    for (let i = 0; i < 5; i++) {
      const ang = t * 0.95 + (i * Math.PI * 2 / 5);
      const nx = gx + Math.cos(ang) * 1.28;
      const ny = 0.15 + Math.sin(ang * 1.5) * 0.35;
      const nz = Math.sin(ang) * 1.28;
      const c = nodeColors[i];
      drawMesh(sphereMesh, mat4TRS([nx, ny, nz], 0, 0, 0, [0.11, 0.11, 0.11]), c, [c[0]*0.3, c[1]*0.3, c[2]*0.3], 0.85, 0.15);
    }

    // 4. Live SKU Stack Bars between Terminal & Settlement Globe
    const barCount = Math.min(6, Math.max(2, state.skuCount + 2));
    for (let b = 0; b < barCount; b++) {
      const h = 0.25 + 0.15 * Math.sin(t * 2.2 + b) + b * 0.09;
      drawMesh(
        boxMesh,
        mat4TRS([-0.15 + b * 0.16, -0.95 + h * 0.5, 0.35], 0, 0, 0, [0.09, h, 0.09]),
        [0.24, 0.82, 0.62], [0.04, 0.22, 0.16], 0.7, 0.25
      );
    }

    requestAnimationFrame(frame);
  }
  requestAnimationFrame(frame);
})();
</script>
</body>
</html>
""".trimIndent()
