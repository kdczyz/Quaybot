#!/usr/bin/env node
/**
 * 公网通道接收端：App 走「产物上传」把 logcat 送回宿主，
 * 文件落在 ~/.dsh/botmode/screens/<botId>/artifacts/devlog-*.txt。
 * 本脚本轮询这些文件，按序合并进 ~/.dsh/devlog/relay-YYYYMMDD.log，并回显 stdout。
 *
 * 启动：node tools/devlog-artifact-tap.mjs --interval 1000
 */
import { readdirSync, statSync, readFileSync, appendFileSync, mkdirSync, existsSync } from 'node:fs'
import { homedir } from 'node:os'
import { join } from 'node:path'

const args = process.argv.slice(2)
const argOf = (n, d) => { const i = args.indexOf(`--${n}`); return i >= 0 && args[i + 1] ? args[i + 1] : d }
const INTERVAL = Number(argOf('interval', '1000'))
const SCREENS = join(homedir(), '.dsh', 'botmode', 'screens')
const OUT_DIR = join(homedir(), '.dsh', 'devlog')
mkdirSync(OUT_DIR, { recursive: true })

const seen = new Set()
const outFile = () => join(OUT_DIR, `relay-${new Date().toISOString().slice(0, 10)}.log`)

function scan() {
  if (!existsSync(SCREENS)) return
  let bots = []
  try { bots = readdirSync(SCREENS) } catch { return }
  for (const bot of bots) {
    const dir = join(SCREENS, bot, 'artifacts')
    let files = []
    try { files = readdirSync(dir) } catch { continue }
    for (const f of files) {
      if (!f.includes('devlog-')) continue
      const full = join(dir, f)
      const key = `${bot}/${f}`
      if (seen.has(key)) continue
      let st
      try { st = statSync(full) } catch { continue }
      if (!st.isFile() || st.size === 0) continue
      if (Date.now() - st.mtimeMs < 300) continue // 可能还在写
      let body = ''
      try { body = readFileSync(full, 'utf8') } catch { continue }
      seen.add(key)
      const header = `\n===== ${new Date().toISOString()} bot=${bot} file=${f} bytes=${st.size} =====\n`
      try { appendFileSync(outFile(), header + body + (body.endsWith('\n') ? '' : '\n')) } catch {}
      process.stdout.write(header + body.slice(0, 4000) + '\n')
    }
  }
}

setInterval(scan, INTERVAL)
scan()
process.stdout.write(`devlog artifact tap watching ${SCREENS} -> ${outFile()}\n`)
