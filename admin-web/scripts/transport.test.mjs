import assert from 'node:assert/strict';
import { test } from 'node:test';
import * as transport from '../src/lib/encrypt.ts';

test('管理端保留既有登录和业务报文格式，不再提供闲置的 AES 示例', () => {
  for (const input of ['演示账户-2026', { name: '示例', count: 3 }]) {
    const value = transport.encryptData(input);
    assert.match(atob(value), /^[0-9a-f]+$/i);
    assert.equal(transport.decryptData(value), typeof input === 'string' ? input : JSON.stringify(input));
  }
  assert.equal('AES' in transport, false);
});
