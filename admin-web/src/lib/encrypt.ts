import CryptoSM from 'sm-crypto';

/** 保留 SmartAdmin 既有登录和表单的序列化约定。 */
function object2string(data: unknown) {
  if (typeof data === 'object') {
    return JSON.stringify(data);
  }

  let str = JSON.stringify(data);
  if (str === undefined) throw new TypeError('请求内容无法序列化');
  if (str.startsWith("'") || str.startsWith('"')) {
    str = str.substring(1);
  }
  if (str.endsWith("'") || str.endsWith('"')) {
    str = str.substring(0, str.length - 1);
  }
  return str;
}

/**
 * 字符串转为数字
 */
function stringToHex(str: string) {
  let hex = '';
  for(let i = 0; i < str.length; i++) {
    hex += str.charCodeAt(i).toString(16).padStart(2, '0');
  }
  return hex;
}

// 此标识属于旧版公开报文协议，浏览器可读。只用于兼容，不得作为业务密钥或替代 HTTPS。
const SM4_KEY = '1024lab__1024lab';

/** 旧接口约定将十六进制文本按 ASCII 编成 Base64。 */
export function encryptData(data: unknown) {
  return data ? btoa(CryptoSM.sm4.encrypt(object2string(data), stringToHex(SM4_KEY))) : null;
}

/** 解码后台返回的兼容报文。 */
export function decryptData(data: string) {
  return data ? CryptoSM.sm4.decrypt(atob(data), stringToHex(SM4_KEY)) : null;
}
