<!--
  * Haoz Work 企业控制台高级登录页（方案 B+：极光玻璃 3D 聚光 × 原创 2.5D 全息 AI 中枢）
  * 与全局四套主题实时联动，内置 3D 视差聚光灯、光纤数据流动画与点击粒子/涟漪特效
-->
<template>
  <div class="haoz-login-bpro" :class="`theme-${currentTheme}`" @click="onStageClick">
    <!-- 顶部栏：品牌标识 + 四套全局主题一键切换 -->
    <header class="login-topbar" @click.stop>
      <div class="login-brand-mini">
        <HaozLogo :size="26" />
        <span>Haoz Work</span>
        <span class="brand-pill">Enterprise Control Plane</span>
      </div>
      <HeaderThemeSwitcher />
    </header>

    <!-- 背景漂移极光球 -->
    <div class="aurora-orb orb-1" />
    <div class="aurora-orb orb-2" />
    <div class="aurora-orb orb-3" />

    <!-- 主悬浮玻璃双栏卡片（3D 微倾视差 + 鼠标聚光灯） -->
    <div
      ref="glassShellRef"
      class="glass-shell"
      :style="cardTiltStyle"
      @mousemove="onCardMouseMove"
      @mouseleave="onCardMouseLeave"
    >
      <div class="spotlight-layer" :style="spotlightStyle" />

      <!-- 左侧：原创 2.5D 高科技全息 AI Gateway 中枢动画 -->
      <section class="holo-pane">
        <div class="holo-head">
          <div class="holo-status">
            <span class="live-dot" />
            <span>AI GATEWAY · ONLINE</span>
          </div>
          <span class="holo-hint">点击核心或节点交互</span>
        </div>

        <div class="iso-scene-wrap" @click.stop="triggerCorePulse($event)">
          <!-- 悬浮微指标浮牌 -->
          <div class="float-chip chip-tl">
            <span>路由延迟</span>
            <span class="chip-mono">{{ gatewayLatency }}ms</span>
          </div>
          <div class="float-chip chip-br">
            <span>安全协议</span>
            <span class="chip-mono">AES-256 · Zero-Trust</span>
          </div>

          <!-- 纯矢量 2.5D 等距全息 AI 网关引擎 -->
          <svg class="iso-svg" viewBox="0 0 480 380" fill="none" xmlns="http://www.w3.org/2000/svg">
            <defs>
              <linearGradient id="hwCoreGrad" x1="0%" y1="0%" x2="100%" y2="100%">
                <stop offset="0%" stop-color="var(--lb-accent)" />
                <stop offset="100%" stop-color="var(--lb-accent-2)" />
              </linearGradient>
              <linearGradient id="hwBeamGrad" x1="0%" y1="0%" x2="100%" y2="0%">
                <stop offset="0%" stop-color="var(--lb-accent)" stop-opacity="0.2" />
                <stop offset="50%" stop-color="var(--lb-accent-2)" stop-opacity="0.95" />
                <stop offset="100%" stop-color="var(--lb-accent)" stop-opacity="0.2" />
              </linearGradient>
              <radialGradient id="hwCoreGlow" cx="50%" cy="50%" r="50%">
                <stop offset="0%" stop-color="var(--lb-accent)" stop-opacity="0.46" />
                <stop offset="60%" stop-color="var(--lb-accent-2)" stop-opacity="0.14" />
                <stop offset="100%" stop-color="var(--lb-accent)" stop-opacity="0" />
              </radialGradient>
              <filter id="hwGlowFilter" x="-30%" y="-30%" width="160%" height="160%">
                <feGaussianBlur stdDeviation="3.6" result="blur" />
                <feMerge>
                  <feMergeNode in="blur" />
                  <feMergeNode in="SourceGraphic" />
                </feMerge>
              </filter>
            </defs>

            <!-- 等距底座平台 -->
            <g opacity="0.92">
              <polygon
                points="240,68 420,172 240,276 60,172"
                fill="var(--lb-iso-base)"
                fill-opacity="0.46"
                stroke="var(--lb-iso-stroke)"
                stroke-width="1"
              />
              <polygon
                points="240,94 382,176 240,258 98,176"
                fill="var(--lb-iso-top)"
                fill-opacity="0.26"
                stroke="var(--lb-iso-stroke)"
                stroke-width="0.9"
                stroke-dasharray="4 4"
              />
            </g>

            <!-- 核心光晕 -->
            <ellipse cx="240" cy="192" rx="115" ry="66" fill="url(#hwCoreGlow)" />

            <!-- 点击脉冲扩散环 -->
            <ellipse
              :key="pulseSeq"
              class="core-pulse-ring"
              :class="{ burst: pulseSeq > 0 }"
              cx="240"
              cy="195"
              rx="76"
              ry="44"
              stroke="var(--lb-accent-2)"
              stroke-width="2.2"
            />

            <!-- 双层反向旋转全息轨道环 -->
            <ellipse
              class="orbit-spin-1"
              cx="240"
              cy="195"
              rx="112"
              ry="62"
              stroke="url(#hwBeamGrad)"
              stroke-width="1.4"
              stroke-dasharray="14 10"
            />
            <ellipse
              class="orbit-spin-2"
              cx="240"
              cy="195"
              rx="86"
              ry="48"
              stroke="var(--lb-accent)"
              stroke-opacity="0.55"
              stroke-width="1.2"
              stroke-dasharray="6 8"
            />

            <!-- 4 条光纤电路通道 -->
            <path d="M 102 104 L 172 144 L 240 184" stroke="var(--lb-iso-stroke)" stroke-width="1.6" />
            <path d="M 378 104 L 308 144 L 240 184" stroke="var(--lb-iso-stroke)" stroke-width="1.6" />
            <path d="M 102 272 L 172 232 L 240 192" stroke="var(--lb-iso-stroke)" stroke-width="1.6" />
            <path d="M 378 272 L 308 232 L 240 192" stroke="var(--lb-iso-stroke)" stroke-width="1.6" />

            <!-- 沿光纤穿梭的发光推理数据包 -->
            <circle r="3.6" fill="var(--lb-accent-2)" filter="url(#hwGlowFilter)">
              <animateMotion dur="2.6s" repeatCount="indefinite" path="M 102 104 L 172 144 L 240 184" />
            </circle>
            <circle r="3.6" fill="var(--lb-accent)" filter="url(#hwGlowFilter)">
              <animateMotion dur="2.2s" begin="0.4s" repeatCount="indefinite" path="M 240 184 L 308 144 L 378 104" />
            </circle>
            <circle r="3.2" fill="var(--lb-accent-3)" filter="url(#hwGlowFilter)">
              <animateMotion dur="2.9s" begin="0.8s" repeatCount="indefinite" path="M 102 272 L 172 232 L 240 192" />
            </circle>
            <circle r="3.2" fill="var(--lb-accent-2)" filter="url(#hwGlowFilter)">
              <animateMotion dur="2.4s" begin="1.1s" repeatCount="indefinite" path="M 240 192 L 308 232 L 378 272" />
            </circle>

            <!-- 中央悬浮 2.5D 量子核心 -->
            <g class="core-float">
              <ellipse cx="240" cy="236" rx="46" ry="24" fill="var(--lb-accent)" fill-opacity="0.22" />
              <polygon
                points="240,162 292,192 240,222 188,192"
                fill="var(--lb-iso-top)"
                stroke="url(#hwCoreGrad)"
                stroke-width="1.6"
              />
              <polygon
                points="188,192 240,222 240,248 188,218"
                fill="var(--lb-iso-base)"
                stroke="var(--lb-iso-stroke)"
                stroke-width="1.2"
              />
              <polygon
                points="292,192 240,222 240,248 292,218"
                fill="var(--lb-iso-base)"
                fill-opacity="0.82"
                stroke="var(--lb-iso-stroke)"
                stroke-width="1.2"
              />

              <polygon
                points="240,114 276,135 240,156 204,135"
                fill="url(#hwCoreGrad)"
                fill-opacity="0.92"
                stroke="#FFFFFF"
                stroke-opacity="0.55"
                stroke-width="1.2"
              />
              <polygon
                points="204,135 240,156 240,194 204,173"
                fill="var(--lb-accent)"
                fill-opacity="0.72"
                stroke="#FFFFFF"
                stroke-opacity="0.3"
                stroke-width="1"
              />
              <polygon
                points="276,135 240,156 240,194 276,173"
                fill="var(--lb-accent-2)"
                fill-opacity="0.78"
                stroke="#FFFFFF"
                stroke-opacity="0.3"
                stroke-width="1"
              />

              <!-- 顶部 H 节点标识 -->
              <path
                d="M 230 130 L 230 140 M 250 130 L 250 140 M 230 135 L 250 135"
                stroke="#FFFFFF"
                stroke-width="2.2"
                stroke-linecap="round"
              />
              <circle cx="240" cy="135" r="2.2" fill="#FFFFFF" />
            </g>

            <!-- 4 个可点击卫星能力节点 -->
            <g class="sat-node" @click.stop="selectNode($event, 'OpenWork 桌面端 · 本地 Agent 工作区与企业身份统一接入')">
              <polygon points="102,80 134,98 102,116 70,98" fill="var(--lb-iso-top)" stroke="var(--lb-accent-2)" stroke-width="1.5" />
              <circle cx="102" cy="98" r="5" fill="var(--lb-accent-2)" />
              <text x="102" y="68" text-anchor="middle" fill="var(--hw-text-primary)" font-size="11" font-weight="600">OpenWork 桌面端</text>
            </g>

            <g class="sat-node" @click.stop="selectNode($event, '上游模型矩阵 · DeepSeek / OpenAI / Anthropic 集中路由与目录同步')">
              <polygon points="378,80 410,98 378,116 346,98" fill="var(--lb-iso-top)" stroke="var(--lb-accent)" stroke-width="1.5" />
              <circle cx="378" cy="98" r="5" fill="var(--lb-accent)" />
              <text x="378" y="68" text-anchor="middle" fill="var(--hw-text-primary)" font-size="11" font-weight="600">上游模型矩阵</text>
            </g>

            <g class="sat-node" @click.stop="selectNode($event, '零信任策略治理 · 云端模型锁、工具审批与全链路安全审计')">
              <polygon points="102,254 134,272 102,290 70,272" fill="var(--lb-iso-top)" stroke="var(--lb-accent-3)" stroke-width="1.5" />
              <circle cx="102" cy="272" r="5" fill="var(--lb-accent-3)" />
              <text x="102" y="309" text-anchor="middle" fill="var(--hw-text-primary)" font-size="11" font-weight="600">零信任策略治理</text>
            </g>

            <g class="sat-node" @click.stop="selectNode($event, '实时配额计量 · 组织与成员级 Token 用量核算与提额审批')">
              <polygon points="378,254 410,272 378,290 346,272" fill="var(--lb-iso-top)" stroke="var(--lb-accent-2)" stroke-width="1.5" />
              <circle cx="378" cy="272" r="5" fill="var(--lb-accent-2)" />
              <text x="378" y="309" text-anchor="middle" fill="var(--hw-text-primary)" font-size="11" font-weight="600">实时配额计量</text>
            </g>
          </svg>
        </div>

        <div class="holo-foot">
          <div>
            <div class="holo-title">Haoz Work 企业 AI 控制面</div>
            <div class="holo-desc">{{ activeNodeDesc }}</div>
          </div>
          <span class="active-node-tag">Control Plane</span>
        </div>
      </section>

      <!-- 右侧：真实管理员登录表单 -->
      <section class="form-pane" @click.stop>
        <div class="form-head">
          <HaozLogo :size="42" />
          <h1 class="form-title">欢迎回到控制台</h1>
          <p class="form-sub">请使用管理员账号登录 Haoz Work 企业控制台</p>
        </div>

        <a-form ref="formRef" layout="vertical" class="login-form" :model="loginForm" :rules="rules">
          <a-form-item label="管理员账号" name="loginName">
            <a-input
              v-model:value.trim="loginForm.loginName"
              size="large"
              placeholder="请输入管理员账号"
              autocomplete="username"
            />
          </a-form-item>

          <a-form-item label="密码" name="password">
            <a-input-password
              v-model:value="loginForm.password"
              size="large"
              autocomplete="current-password"
              placeholder="请输入登录密码"
            />
          </a-form-item>

          <a-form-item v-if="emailCodeShowFlag" label="邮箱验证码" name="emailCode">
            <div class="inline-row">
              <a-input
                v-model:value="loginForm.emailCode"
                size="large"
                autocomplete="one-time-code"
                placeholder="请输入邮箱验证码"
              />
              <a-button
                size="large"
                type="default"
                class="code-btn"
                :disabled="emailCodeButtonDisabled"
                @click="sendSmsCode"
              >
                {{ emailCodeTips }}
              </a-button>
            </div>
          </a-form-item>

          <a-form-item label="图形验证码" name="captchaCode">
            <div class="inline-row">
              <a-input
                v-model:value.trim="loginForm.captchaCode"
                size="large"
                placeholder="请输入验证码"
              />
              <img
                v-if="captchaBase64Image"
                class="captcha-img"
                :src="captchaBase64Image"
                alt="点击刷新验证码"
                title="点击刷新验证码"
                @click="getCaptcha"
              />
            </div>
          </a-form-item>

          <a-form-item class="submit-item">
            <button
              ref="submitBtnRef"
              type="button"
              class="haoz-submit-btn"
              :disabled="submitting"
              @click="onLoginClick"
            >
              <span v-if="submitting" class="btn-spinner" />
              <span>{{ submitting ? '正在校验凭据...' : '登录控制台' }}</span>
            </button>
          </a-form-item>
        </a-form>

        <div class="form-foot">
          <span>Enterprise AI Gateway</span>
          <span>Powered by Haoz Work</span>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { message } from 'ant-design-vue';
  import { computed, onMounted, onUnmounted, reactive, ref } from 'vue';
  import { useRouter } from 'vue-router';
  import { loginApi } from '/@/api/system/login-api';
  import { SmartLoading } from '/@/components/framework/smart-loading';
  import { LOGIN_DEVICE_ENUM } from '/@/constants/system/login-device-const';
  import { useUserStore } from '/@/store/modules/system/user';
  import { buildRoutes } from '/@/router/index';
  import { smartSentry } from '/@/lib/smart-sentry';
  import { encryptData } from '/@/lib/encrypt';
  import { localSave } from '/@/utils/local-util';
  import LocalStorageKeyConst from '/@/constants/local-storage-key-const';
  import { useDictStore } from '/@/store/modules/system/dict';
  import { dictApi } from '/@/api/support/dict-api';
  import HaozLogo from '/@/components/framework/haoz-logo/index.vue';
  import HeaderThemeSwitcher from '/@/layout/components/header-user-space/header-theme-switcher.vue';
  import { useAppConfigStore } from '/@/store/modules/system/app-config';

  const appConfigStore = useAppConfigStore();
  const currentTheme = computed(() => appConfigStore.themePreset || 'obsidian');

  // --------------------- 3D 视差、聚光灯与全息交互特效 ---------------------
  const glassShellRef = ref<HTMLElement | null>(null);
  const submitBtnRef = ref<HTMLElement | null>(null);
  const tilt = reactive({ rx: 0, ry: 0, sx: 0, sy: 0, active: false });
  const pulseSeq = ref(0);
  const gatewayLatency = ref(14);
  const activeNodeDesc = ref('集中纳管上游大模型、桌面安全策略与组织用量');

  const cardTiltStyle = computed(() => ({
    transform: `rotateX(${tilt.rx}deg) rotateY(${tilt.ry}deg)`,
  }));

  const spotlightStyle = computed(() => ({
    opacity: tilt.active ? 1 : 0,
    background: `radial-gradient(360px circle at ${tilt.sx}px ${tilt.sy}px, var(--lb-spotlight), transparent 65%)`,
  }));

  function onCardMouseMove(e: MouseEvent) {
    const el = glassShellRef.value;
    if (!el) return;
    const rect = el.getBoundingClientRect();
    const x = e.clientX - rect.left;
    const y = e.clientY - rect.top;
    tilt.sx = x;
    tilt.sy = y;
    tilt.rx = Number((((y / rect.height) - 0.5) * -3.8).toFixed(2));
    tilt.ry = Number((((x / rect.width) - 0.5) * 3.8).toFixed(2));
    tilt.active = true;
  }

  function onCardMouseLeave() {
    tilt.rx = 0;
    tilt.ry = 0;
    tilt.active = false;
  }

  /**
   * 触发左侧 2.5D 核心脉冲波扩散
   */
  function triggerCorePulse(e?: MouseEvent) {
    pulseSeq.value += 1;
    gatewayLatency.value = 11 + Math.floor(Math.random() * 7);
    if (e) {
      spawnClickHalo(e.clientX, e.clientY);
    }
  }

  function selectNode(e: MouseEvent, desc: string) {
    activeNodeDesc.value = desc;
    triggerCorePulse(e);
  }

  /**
   * 点击背景扩散光环波纹
   */
  function spawnClickHalo(x: number, y: number) {
    const halo = document.createElement('div');
    halo.className = 'hw-click-halo';
    halo.style.left = `${x}px`;
    halo.style.top = `${y}px`;
    document.body.appendChild(halo);
    window.setTimeout(() => halo.remove(), 680);
  }

  function onStageClick(e: MouseEvent) {
    spawnClickHalo(e.clientX, e.clientY);
  }

  /**
   * 按钮点击涟漪 + 粒子微爆特效
   */
  function spawnButtonBurst(e?: MouseEvent) {
    const btn = submitBtnRef.value;
    if (!btn) return;
    const rect = btn.getBoundingClientRect();
    const cx = e ? e.clientX : rect.left + rect.width / 2;
    const cy = e ? e.clientY : rect.top + rect.height / 2;

    const ripple = document.createElement('span');
    ripple.className = 'hw-btn-ripple';
    const size = Math.max(rect.width, rect.height);
    ripple.style.width = `${size}px`;
    ripple.style.height = `${size}px`;
    ripple.style.left = `${cx - rect.left - size / 2}px`;
    ripple.style.top = `${cy - rect.top - size / 2}px`;
    btn.appendChild(ripple);
    window.setTimeout(() => ripple.remove(), 580);

    const colors = ['#A78BFA', '#38BDF8', '#34D399', '#FBBF24', '#FFFFFF'];
    for (let i = 0; i < 14; i++) {
      const dot = document.createElement('span');
      dot.className = 'hw-spark-dot';
      const angle = (Math.PI * 2 * i) / 14 + (Math.random() - 0.5) * 0.25;
      const dist = 34 + Math.random() * 44;
      dot.style.left = `${cx}px`;
      dot.style.top = `${cy}px`;
      dot.style.background = colors[i % colors.length];
      dot.style.setProperty('--dx', `${Math.cos(angle) * dist}px`);
      dot.style.setProperty('--dy', `${Math.sin(angle) * dist}px`);
      document.body.appendChild(dot);
      window.setTimeout(() => dot.remove(), 740);
    }
  }

  // --------------------- 真实管理员登录表单逻辑 ---------------------
  const loginForm = reactive({
    loginName: 'admin',
    password: '',
    captchaCode: '',
    captchaUuid: '',
    emailCode: '',
    loginDevice: LOGIN_DEVICE_ENUM.PC.value,
  });

  const rules = {
    loginName: [{ required: true, message: '请输入管理员账号' }],
    password: [{ required: true, message: '请输入登录密码' }],
    captchaCode: [{ required: true, message: '请输入图形验证码' }],
  };

  const router = useRouter();
  const formRef = ref();
  const submitting = ref(false);

  function handleKeyup(e: KeyboardEvent) {
    if (e.key === 'Enter') {
      onLogin();
    }
  }

  onMounted(() => {
    window.addEventListener('keyup', handleKeyup);
    getCaptcha();
    getTwoFactorLoginFlag();
  });

  onUnmounted(() => {
    window.removeEventListener('keyup', handleKeyup);
    stopRefreshCaptchaInterval();
    if (countDownTimer) {
      clearInterval(countDownTimer);
      countDownTimer = null;
    }
  });

  function onLoginClick(e: MouseEvent) {
    spawnButtonBurst(e);
    triggerCorePulse();
    onLogin();
  }

  async function onLogin() {
    if (!formRef.value || submitting.value) {
      return;
    }
    try {
      await formRef.value.validate();
    } catch {
      return;
    }

    try {
      submitting.value = true;
      SmartLoading.show();
      const encryptPasswordForm = Object.assign({}, loginForm, {
        password: encryptData(loginForm.password),
      });
      const res = await loginApi.login(encryptPasswordForm);
      stopRefreshCaptchaInterval();
      localSave(LocalStorageKeyConst.USER_TOKEN, res.data.token ? res.data.token : '');
      message.success('登录成功');
      useUserStore().setUserLoginInfo(res.data);
      const dictRes = await dictApi.getAllDictData();
      useDictStore().initData(dictRes.data);
      buildRoutes();
      router.push('/home');
    } catch (e: any) {
      if (e?.data && e.data.code !== 0) {
        loginForm.captchaCode = '';
        getCaptcha();
      }
      smartSentry.captureError(e);
    } finally {
      submitting.value = false;
      SmartLoading.hide();
    }
  }

  // --------------------- 图形验证码 ---------------------
  const captchaBase64Image = ref('');
  let refreshCaptchaInterval: ReturnType<typeof setInterval> | null = null;

  async function getCaptcha() {
    try {
      const captchaResult = await loginApi.getCaptcha();
      captchaBase64Image.value = captchaResult.data.captchaBase64Image;
      loginForm.captchaUuid = captchaResult.data.captchaUuid;
      beginRefreshCaptchaInterval(captchaResult.data.expireSeconds);
    } catch (e) {
      smartSentry.captureError(e);
    }
  }

  function beginRefreshCaptchaInterval(expireSeconds: number) {
    if (refreshCaptchaInterval === null && expireSeconds > 10) {
      refreshCaptchaInterval = setInterval(getCaptcha, (expireSeconds - 5) * 1000);
    }
  }

  function stopRefreshCaptchaInterval() {
    if (refreshCaptchaInterval !== null) {
      clearInterval(refreshCaptchaInterval);
      refreshCaptchaInterval = null;
    }
  }

  // --------------------- 双因子邮箱验证码 ---------------------
  const emailCodeShowFlag = ref(false);
  const emailCodeTips = ref('获取验证码');
  const emailCodeButtonDisabled = ref(false);
  let countDownTimer: ReturnType<typeof setInterval> | null = null;

  function runCountDown() {
    emailCodeButtonDisabled.value = true;
    let countDown = 60;
    emailCodeTips.value = `${countDown}s`;
    countDownTimer = setInterval(() => {
      if (countDown > 1) {
        countDown--;
        emailCodeTips.value = `${countDown}s`;
      } else {
        if (countDownTimer) {
          clearInterval(countDownTimer);
          countDownTimer = null;
        }
        emailCodeButtonDisabled.value = false;
        emailCodeTips.value = '获取验证码';
      }
    }, 1000);
  }

  async function getTwoFactorLoginFlag() {
    try {
      const result = await loginApi.getTwoFactorLoginFlag();
      emailCodeShowFlag.value = result.data;
    } catch (e) {
      smartSentry.captureError(e);
    }
  }

  async function sendSmsCode() {
    try {
      SmartLoading.show();
      await loginApi.sendLoginEmailCode(loginForm.loginName);
      message.success('验证码已发送至邮箱，请注意查收');
      runCountDown();
    } catch (e) {
      smartSentry.captureError(e);
    } finally {
      SmartLoading.hide();
    }
  }
</script>

<style lang="less" scoped>
  @import './login.less';
</style>

<style lang="less">
  /* 全局挂载到 body 的点击光环与粒子特效 */
  .hw-click-halo {
    position: fixed;
    pointer-events: none;
    z-index: 9998;
    width: 86px;
    height: 86px;
    border-radius: 50%;
    transform: translate(-50%, -50%) scale(0);
    border: 1.5px solid #38bdf8;
    box-shadow: 0 0 18px rgba(56, 189, 248, 0.45);
    animation: hwHaloExpand 0.65s cubic-bezier(0.16, 1, 0.3, 1) forwards;
  }

  @keyframes hwHaloExpand {
    0% {
      transform: translate(-50%, -50%) scale(0.15);
      opacity: 0.9;
    }
    100% {
      transform: translate(-50%, -50%) scale(1.65);
      opacity: 0;
    }
  }

  .hw-spark-dot {
    position: fixed;
    pointer-events: none;
    z-index: 9999;
    width: 5px;
    height: 5px;
    border-radius: 50%;
    animation: hwSparkFly 0.72s cubic-bezier(0.16, 1, 0.3, 1) forwards;
  }

  @keyframes hwSparkFly {
    0% {
      transform: translate(0, 0) scale(1);
      opacity: 1;
    }
    100% {
      transform: translate(var(--dx), var(--dy)) scale(0);
      opacity: 0;
    }
  }

  .hw-btn-ripple {
    position: absolute;
    border-radius: 50%;
    background: rgba(255, 255, 255, 0.38);
    transform: scale(0);
    animation: hwBtnRipple 0.55s ease-out forwards;
    pointer-events: none;
  }

  @keyframes hwBtnRipple {
    to {
      transform: scale(4);
      opacity: 0;
    }
  }
</style>
