#!/usr/bin/env node
/**
 * DevLog 接收端（本机）：手机端开发者包把 logcat 实时 POST 到这里。
 *
 *   POST /ingest?dev=<设备>&seq=<批次号>   正文 = 纯文本日志，逐批追加落盘并回显到 stdout
 *   GET  /healthz                        存活探针
 *
 * 落盘：~/.dsh/devlog/devlog-YYYYMMDD.log
 * 启动：node tools/devlog-receiver.mjs --port 8799 --host 0.0.0.0
 */
import { createServer } from 'node:http'
import { mkdirSync, appendFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { join } from 'node:path'

const args = process.argv.slice(2)
const argOf = (name, fallback) => {
  const i = args.indexOf(`--${name}`)
  return i >= 0 && args[i + 1] ? args[i + 1] : fallback
}
const PORT = Number(argOf('port', process.env.DEVLOG_PORT || '8799'))
const HOST = argOf('host', '0.0.0.0')
const DIR = join(homedir(), '.dsh', 'devlog')
mkdirSync(DIR, { recursive: true })

const stamp = () => new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19)
let currentDay = new Date().toISOString().slice(0, 10)
let file = join(DIR, `devlog-${currentDay}.log`)

let batches = 0
let bytes = 0

const server = createServer((req, res) => {
  const url = new URL(req.url || '/', `http://${req.headers.host || 'local'}`)

  if (url.pathname === '/healthz') {
    res.writeHead(200, { 'content-type': 'application/json' })
    res.end(JSON.stringify({ ok: true, batches, bytes, file }))
    return
  }

  if (url.pathname !== '/ingest') {
    res.writeHead(404, { 'content-type': 'application/json' })
    res.end('{"ok":false,"error":"not_found"}')
    return
  }

  const chunks = []
  let total = 0
  req.on('data', (c) => {
    total += c.length
    if (total > 8 * 1024 * 1024) {
      req.destroy()
      return
    }
    chunks.push(c)
  })
  req.on('end', () => {
    const body = Buffer.concat(chunks).toString('utf8')
    const day = new Date().toISOString().slice(0, 10)
    if (day !== currentDay) {
      currentDay = day
      file = join(DIR, `devlog-${currentDay}.log`)
    }
    const dev = url.searchParams.get('dev') || 'unknown'
    const seq = url.searchParams.get('seq') || '-'
    const header = `\n===== ${stamp()} dev=${dev} seq=${seq} bytes=${total} =====\n`
    try {
      appendFileSync(file, header + body + (body.endsWith('\n') ? '' : '\n'))
    } catch (e) {
      process.stderr.write(`write failed: ${e?.message}\n`)
    }
    batches += 1
    bytes += total
    // 回显到 stdout：开发时可 `tail -f` 直接看手机日志
    process.stdout.write(header + body + (body.endsWith('\n') ? '' : '\n'))
    res.writeHead(200, { 'content-type': 'application/json' })
    res.end(JSON.stringify({ ok: true, batches, file }))
  })
  req.on('error', () => {})
})

server.listen(PORT, HOST, () => {
  process.stdout.write(`devlog receiver listening on ${HOST}:${PORT} -> ${file}\n`)
})
server.on('error', (e) => {
  process.stderr.write(`listen failed: ${e?.message}\n`)
  process.exit(1)
})
