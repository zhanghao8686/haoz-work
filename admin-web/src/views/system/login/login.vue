<!--
  * Haoz Work 企业控制台极简登录页
-->
<template>
  <div class="haoz-login-page">
    <!-- 右上角可直接体验四套主题切换 -->
    <div class="login-topbar">
      <div class="login-brand-mini">
        <HaozLogo :size="26" />
        <span>Haoz Work</span>
      </div>
      <HeaderThemeSwitcher />
    </div>

    <div class="login-card">
      <div class="login-header">
        <HaozLogo :size="44" />
        <h1 class="login-title">登录 Haoz Work 企业控制台</h1>
        <p class="login-subtitle">统一管理组织身份、AI 模型网关、配额计量与桌面安全策略</p>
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
          <a-button type="primary" size="large" block :loading="submitting" @click="onLogin">
            登录控制台
          </a-button>
        </a-form-item>
      </a-form>

      <div class="login-footer">
        <span>Haoz Work Enterprise AI Control Plane</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { message } from 'ant-design-vue';
  import { onMounted, onUnmounted, reactive, ref } from 'vue';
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

  /**
   * 提交管理员登录并加载权限路由与数据字典
   */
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
