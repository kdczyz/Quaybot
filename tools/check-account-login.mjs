#!/usr/bin/env node
/**
 * DeepSeek 账号登录链路自检（宿主侧）。
 *
 * 目的：把「App 端问题」和「网关/插件端问题」分开。
 * 它模拟手机 App 发起登录时做的事：
 *   1. 用 launch token 换 dsh-auth cookie；
 *   2. account/startSignIn 传一个 loopback callbackOrigin（App 现在的行为）；
 *   3. 轮询 account/getState 看 attempt 是否进入 waiting-browser 并拿到 authorizeUrl；
 *   4. 取消 attempt，不留残留。
 *
 * 用法：
 *   node tools/check-account-login.mjs --url http://10.0.0.140:3080 --token <launchToken>
 *   node tools/check-account-login.mjs --url https://xxx.trycloudflare.com --token <launchToken>
 *
 * 退出码：0 = 网关侧登录链路正常；2 = 网关拒绝（会打印原因）；1 = 用法/网络错误。
 */

const args = process.argv.slice(2)
const getArg = (name) => {
  const i = args.indexOf(`--${name}`)
  return i >= 0 ? args[i + 1] : undefined
}

const base = (getArg('url') || process.env.DSH_URL || 'http://127.0.0.1:3080').replace(/\/+$/, '')
const token = getArg('token') || process.env.DSH_TOKEN || ''
if (!token) {
  console.error('usage: node tools/check-account-login.mjs --url <gateway> --token <launchToken>')
  process.exit(1)
}

const fail = (msg) => { console.error(`✗ ${msg}`); process.exit(2) }

const rpc = async (method, payload, cookie) => {
  const res = await fetch(`${base}/api/${method}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', ...(cookie ? { cookie } : {}) },
    body: JSON.stringify({ type: 'client-request', rpcId: Math.random().toString(36).slice(2), method, payload }),
  })
  const text = await res.text()
  let json
  try { json = JSON.parse(text) } catch { fail(`HTTP ${res.status} non-JSON: ${text.slice(0, 160)}`) }
  const result = json?.result
  if (!result) fail(`HTTP ${res.status} unexpected body: ${text.slice(0, 160)}`)
  if (!result.ok) fail(`网关拒绝 ${method}: ${result.error?.code}: ${result.error?.message}`)
  return result.value
}

// 1) token → cookie
const login = await fetch(`${base}/?token=${encodeURIComponent(token)}`, { redirect: 'manual' })
const cookie = login.headers.getSetCookie().map((c) => c.split(';')[0]).join('; ')
if (!cookie) fail(`token 兑换 cookie 失败（HTTP ${login.status}）——token 可能已过期，重开 dsh web 链接`)

// 2) 前置状态
const before = await rpc('account/getState', { args: {} }, cookie)
console.log(`状态: ${before.status}`)

// 3) 用 loopback origin 发起（App 现在的行为）
const origin = `http://127.0.0.1:${Math.floor(10000 + Math.random() * 40000)}`
let started
try {
  started = await rpc('account/startSignIn', {
    args: {
      client: { version: 'dsh-remote-android/0.1', locale: 'zh', timezoneOffsetSeconds: -(new Date().getTimezoneOffset() * 60) },
      callbackOrigin: origin,
      loginSource: 'web',
    },
  }, cookie)
} catch (e) {
  fail(`startSignIn 失败: ${e.message}`)
}

// 4) 轮询 authorizeUrl
let state = started
let authorizeUrl = started?.attempt?.authorizeUrl
for (let i = 0; i < 16 && !authorizeUrl; i++) {
  await new Promise((r) => setTimeout(r, 500))
  state = await rpc('account/getState', { args: {} }, cookie)
  authorizeUrl = state?.attempt?.authorizeUrl
}
const attempt = state?.attempt
console.log(`attempt: id=${attempt?.id ?? '-'} phase=${attempt?.phase ?? '-'}`)

// 5) 清理
if (attempt?.id) await rpc('account/cancelSignIn', { args: { attemptId: attempt.id } }, cookie).catch(() => {})

if (!authorizeUrl) fail(`网关没有返回授权链接（phase=${attempt?.phase ?? '-'}, errorCode=${attempt?.errorCode ?? '-'}）`)
console.log(`✓ 授权链接已生成（callbackOrigin=${origin}）`)
console.log(`  ${authorizeUrl}`)
console.log('  网关侧登录链路正常：若 App 仍失败，问题在 App 的 callbackOrigin 或本地回调转发；不是网关/插件。')
process.exit(0)
