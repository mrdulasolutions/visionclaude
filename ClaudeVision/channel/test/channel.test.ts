// bun test — canal VisionClaude (V2 do GOAL 4,6→4,8): health/auth/phone/tts/message + E2E bus canal→CHICA
import { test, expect } from 'bun:test'
import { readFileSync } from 'node:fs'
import { spawnSync } from 'node:child_process'

const BASE = process.env.VISIONCLAUDE_TEST_BASE ?? 'http://localhost:18790'

test('health ok + tts configurado', async () => {
  const j = await (await fetch(BASE + '/health')).json() as Record<string, unknown>
  expect(j.status).toBe('ok')
  expect(j.tts).toBe(true)
})

test('phone + manifest + sw respondem 200', async () => {
  for (const p of ['/phone', '/manifest.webmanifest', '/sw.js']) {
    const r = await fetch(BASE + p)
    expect(r.status).toBe(200)
  }
  const html = await (await fetch(BASE + '/phone')).text()
  expect(html).toContain('ouvir (ElevenLabs)')
})

test('auth obrigatório em /activity', async () => {
  const r = await fetch(BASE + '/activity')
  expect(r.status).toBe(401)
})

test('token só de localhost', async () => {
  const j = await (await fetch(BASE + '/token')).json() as { token?: string }
  expect(j.token && j.token.length).toBeGreaterThanOrEqual(16)
})

test('tts elevenlabs devolve audio/mpeg', async () => {
  const r = await fetch(BASE + '/tts', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ text: 'teste do bun test no canal' }),
  })
  expect(r.status).toBe(200)
  expect(r.headers.get('content-type')).toContain('audio/mpeg')
  expect((await r.arrayBuffer()).byteLength).toBeGreaterThan(1000)
})

test('message entregue (200 + ok)', async () => {
  const token = ((await (await fetch(BASE + '/token')).json()) as { token: string }).token
  const r = await fetch(BASE + '/message', {
    method: 'POST',
    headers: { 'content-type': 'application/json', authorization: 'Bearer ' + token },
    body: JSON.stringify({ text: 'ping do teste bun', source: 'iphone' }),
  })
  expect(r.status).toBe(200)
  const j = await r.json() as { ok?: boolean }
  expect(j.ok).toBe(true)
})

test('E2E bus canal→CHICA: ws message vira reply da CHICA', async () => {
  const token = ((await (await fetch(BASE + '/token')).json()) as { token: string }).token
  const ws = new WebSocket(BASE + '/ws?token=' + encodeURIComponent(token))
  const reply = await new Promise<string>((resolve, reject) => {
    const t = setTimeout(() => reject(new Error('timeout 120s esperando reply do bridge')), 120000)
    ws.onmessage = (ev) => {
      const m = JSON.parse(String(ev.data)) as { type: string; text?: string }
      if (m.type === 'reply' && m.text) { clearTimeout(t); resolve(m.text) }
    }
    ws.onopen = () => ws.send(JSON.stringify({ id: 'e2e-bridge-1', text: 'em uma frase: o que a CHICA autônoma responde sobre si mesma?', source: 'iphone' }))
    ws.onerror = (e) => reject(new Error('ws error'))
  })
  ws.close()
  expect(reply.length).toBeGreaterThan(10)
}, 130000)

test('E2E frame real: captura PIL → WS → bridge CHICA → reply', async () => {
  const png = 'C:/Users/rudson.oliveira/Downloads/DRAEL CODE/runs/frame-real-test.png'
  spawnSync('python', ['-c', "from PIL import ImageGrab; ImageGrab.grab().save(r'" + png.replace(/\//g, '\\') + "')"], { timeout: 30000 })
  const b64 = readFileSync(png).toString('base64')
  const token = ((await (await fetch(BASE + '/token')).json()) as { token: string }).token
  const ws = new WebSocket(BASE + '/ws?token=' + encodeURIComponent(token))
  const reply = await new Promise<string>((resolve, reject) => {
    const t = setTimeout(() => reject(new Error('timeout 120s frame real')), 120000)
    ws.onmessage = (ev) => {
      const m = JSON.parse(String(ev.data)) as { type: string; text?: string }
      if (m.type === 'reply' && m.text) { clearTimeout(t); resolve(m.text) }
    }
    ws.onopen = () => ws.send(JSON.stringify({ id: 'e2e-frame-1', text: 'uma frase: o que ha neste frame da tela real?', source: 'iphone', image: b64 }))
    ws.onerror = () => reject(new Error('ws error'))
  })
  ws.close()
  expect(reply.length).toBeGreaterThan(10)
}, 130000)