#!/usr/bin/env bun
/**
 * VisionClaude Channel for Claude Code.
 *
 * Bridges an iOS app (camera + voice + Meta Ray-Ban glasses) into a running
 * Claude Code session via the MCP channel contract. Messages from the phone
 * arrive over WebSocket/HTTP and are pushed as channel notifications. Claude
 * replies via the reply tool, which forwards back to the iOS app.
 *
 * Supports:
 *  - Text messages (voice transcriptions)
 *  - Image uploads (camera frames, glasses frames)
 *  - Voice + image combo (describe what I see)
 *  - File attachments
 *  - ElevenLabs TTS for voice responses
 */

import { Server } from '@modelcontextprotocol/sdk/server/index.js'
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js'
import {
  ListToolsRequestSchema,
  CallToolRequestSchema,
} from '@modelcontextprotocol/sdk/types.js'
import { readFileSync, writeFileSync, mkdirSync, statSync, copyFileSync, existsSync } from 'fs'
import { homedir, networkInterfaces } from 'os'
import { join, extname, basename } from 'path'
import type { ServerWebSocket } from 'bun'

// ── Config ──────────────────────────────────────────────────────────────────
const PORT = Number(process.env.VISIONCLAUDE_PORT ?? 18790)
const STATE_DIR = join(homedir(), '.claude', 'channels', 'visionclaude')
const INBOX_DIR = join(STATE_DIR, 'inbox')    // images from phone
const OUTBOX_DIR = join(STATE_DIR, 'outbox')  // files from Claude
const ENV_FILE = join(STATE_DIR, '.env')

// Load .env for ElevenLabs key
try {
  for (const line of readFileSync(ENV_FILE, 'utf8').split('\n')) {
    const m = line.match(/^(\w+)=(.*)$/)
    if (m && process.env[m[1]] === undefined) process.env[m[1]] = m[2]
  }
} catch {}

let ELEVENLABS_KEY = process.env.ELEVENLABS_API_KEY ?? ''
const ELEVENLABS_VOICE = process.env.ELEVENLABS_VOICE_ID ?? 'XB0fDUnXU5powFXDhCwa' // Charlotte
const ELEVENLABS_MODEL = 'eleven_flash_v2_5'

// ── Auth ──────────────────────────────────────────────────────────────────
// Generate a random token on first run, save it, reuse on restarts
function loadOrCreateToken(): string {
  const tokenFile = join(STATE_DIR, '.channel-token')
  try {
    const existing = readFileSync(tokenFile, 'utf8').trim()
    if (existing.length >= 16) return existing
  } catch {}
  // Generate a 32-char hex token
  const token = Array.from(crypto.getRandomValues(new Uint8Array(16)))
    .map(b => b.toString(16).padStart(2, '0'))
    .join('')
  mkdirSync(STATE_DIR, { recursive: true })
  writeFileSync(tokenFile, token, { mode: 0o600 })
  return token
}
const CHANNEL_TOKEN = process.env.VISIONCLAUDE_TOKEN ?? loadOrCreateToken()

function checkAuth(req: Request): boolean {
  // Check Authorization header: "Bearer <token>"
  const authHeader = req.headers.get('authorization')
  if (authHeader === `Bearer ${CHANNEL_TOKEN}`) return true
  // Check query param: ?token=<token>
  const url = new URL(req.url)
  if (url.searchParams.get('token') === CHANNEL_TOKEN) return true
  return false
}

function unauthorized(): Response {
  return Response.json(
    { error: 'unauthorized', hint: 'Set the channel token in iOS app Settings → Channel Token' },
    { status: 401 }
  )
}

// ── Types ───────────────────────────────────────────────────────────────────
type WireOut =
  | { type: 'reply'; id: string; text: string; audio_url?: string }
  | { type: 'status'; status: string }
  | { type: 'thinking'; text: string }

const clients = new Set<ServerWebSocket<unknown>>()
let seq = 0

// Activity log (last 50 messages)
type ActivityEntry = { ts: string; direction: 'in' | 'out'; source: string; text: string; hasImage?: boolean }
const activityLog: ActivityEntry[] = []
function logActivity(entry: ActivityEntry) {
  activityLog.unshift(entry)
  if (activityLog.length > 50) activityLog.length = 50
}

function nextId() { return `vc${Date.now()}-${++seq}` }

function broadcast(m: WireOut) {
  const data = JSON.stringify(m)
  for (const ws of clients) if (ws.readyState === 1) ws.send(data)
}

function log(msg: string) {
  process.stderr.write(`[visionclaude] ${msg}\n`)
}

// ── ElevenLabs TTS ──────────────────────────────────────────────────────────
async function generateTTS(text: string): Promise<string | undefined> {
  if (!ELEVENLABS_KEY) return undefined
  try {
    const resp = await fetch(
      `https://api.elevenlabs.io/v1/text-to-speech/${ELEVENLABS_VOICE}`,
      {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'xi-api-key': ELEVENLABS_KEY,
        },
        body: JSON.stringify({
          text: text.slice(0, 2000),
          model_id: ELEVENLABS_MODEL,
          voice_settings: { stability: 0.5, similarity_boost: 0.75 },
        }),
      }
    )
    if (!resp.ok) {
      log(`TTS error: ${resp.status}`)
      return undefined
    }
    mkdirSync(OUTBOX_DIR, { recursive: true })
    const buf = Buffer.from(await resp.arrayBuffer())
    const name = `tts-${Date.now()}.mp3`
    writeFileSync(join(OUTBOX_DIR, name), buf)
    return `/files/${name}`
  } catch (e) {
    log(`TTS error: ${e}`)
    return undefined
  }
}

// ── MCP Channel Server ──────────────────────────────────────────────────────
const mcp = new Server(
  { name: 'visionclaude', version: '1.0.0' },
  {
    capabilities: {
      tools: {},
      experimental: { 'claude/channel': {} },
    },
    instructions: [
      'VisionClaude bridges an iOS app with camera, voice, and Meta Ray-Ban glasses.',
      '',
      'Messages arrive as <channel source="visionclaude" ...>.',
      'If the tag has a file_path attribute, Read that file — it is an image from the phone camera or glasses.',
      '',
      'IMPORTANT VISION INSTRUCTIONS:',
      '- When an image is attached, ALWAYS describe what you see with high specificity.',
      '- Read all visible text exactly (signs, screens, labels, brands, prices).',
      '- Use proper nouns: "silver MacBook Pro" not "a laptop", "iPhone 15 Pro" not "a phone".',
      '- Note spatial relationships: "to the left of", "behind the", "on top of".',
      '- Be conversational — the user is wearing glasses or holding a phone, speak naturally.',
      '',
      'Reply ONLY through the reply tool — your transcript output never reaches the iOS app.',
      'Keep replies concise (1-3 sentences) for voice responses unless asked for detail.',
      `The iOS app connects via WebSocket at ws://localhost:${PORT}/ws.`,
    ].join('\n'),
  },
)

// ── Tools: reply + reply_with_voice ─────────────────────────────────────────
mcp.setRequestHandler(ListToolsRequestSchema, async () => ({
  tools: [
    {
      name: 'reply',
      description: 'Send a text reply to the VisionClaude iOS app. If ElevenLabs is configured, TTS audio is generated automatically.',
      inputSchema: {
        type: 'object',
        properties: {
          text: { type: 'string', description: 'The reply text' },
          reply_to: { type: 'string', description: 'Message ID to reply to (optional)' },
          files: { type: 'array', items: { type: 'string' }, description: 'File paths to attach' },
        },
        required: ['text'],
      },
    },
    {
      name: 'edit_message',
      description: 'Edit a previously sent reply.',
      inputSchema: {
        type: 'object',
        properties: {
          message_id: { type: 'string' },
          text: { type: 'string' },
        },
        required: ['message_id', 'text'],
      },
    },
  ],
}))

mcp.setRequestHandler(CallToolRequestSchema, async req => {
  const args = (req.params.arguments ?? {}) as Record<string, unknown>
  try {
    switch (req.params.name) {
      case 'reply': {
        const text = args.text as string
        const id = nextId()

        // Generate TTS audio in parallel
        const audioPromise = generateTTS(text)

        // Handle file attachments
        const files = (args.files as string[] | undefined) ?? []
        if (files[0]) {
          mkdirSync(OUTBOX_DIR, { recursive: true })
          const ext = extname(files[0]).toLowerCase()
          const out = `${Date.now()}-${Math.random().toString(36).slice(2, 8)}${ext}`
          copyFileSync(files[0], join(OUTBOX_DIR, out))
        }

        const audioUrl = await audioPromise
        broadcast({ type: 'reply', id, text, audio_url: audioUrl })
        logActivity({ ts: new Date().toISOString(), direction: 'out', source: 'claude', text: text.slice(0, 100) })
        log(`→ reply: ${text.slice(0, 80)}${text.length > 80 ? '...' : ''}`)

        return { content: [{ type: 'text', text: `sent ${id}${audioUrl ? ' (with audio)' : ''}` }] }
      }

      case 'edit_message': {
        broadcast({ type: 'reply', id: args.message_id as string, text: args.text as string })
        return { content: [{ type: 'text', text: 'ok' }] }
      }

      default:
        return { content: [{ type: 'text', text: `unknown: ${req.params.name}` }], isError: true }
    }
  } catch (err) {
    return {
      content: [{ type: 'text', text: `${req.params.name}: ${err instanceof Error ? err.message : err}` }],
      isError: true,
    }
  }
})

// Connect MCP over stdio
await mcp.connect(new StdioServerTransport())

// ── Bridge canal→CHICA (bus de entrada do cérebro autônomo) ───────────────
const BRIDGE_CHICA = process.env.VISIONCLAUDE_BRIDGE_CHICA ?? 'http://localhost:8125'
async function bridgeToChica(id: string, text: string, image?: { path: string; name: string; b64?: string }): Promise<string | undefined> {
  if (BRIDGE_CHICA === 'off' || !text) return undefined
  try {
    const body: Record<string, unknown> = { message: text, clientTurnId: 'vc-' + id }
    if (image) {
      const b64 = image.b64 ?? readFileSync(image.path).toString('base64')
      body.uploadedAttachment = { base64Data: b64, mime: 'image/jpeg', fileName: image.name, name: image.name }
    }
    const r = await fetch(BRIDGE_CHICA + '/api/chica-v2/erp-turn', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(body),
    })
    const j = (await r.json()) as { ok?: boolean; reply?: string }
    return j && j.reply ? j.reply : undefined
  } catch (e) {
    log(`bridge chica: ${e}`)
    return undefined
  }
}

// ── Deliver messages from iOS to Claude ─────────────────────────────────────
function deliver(
  id: string,
  text: string,
  source: 'iphone' | 'rayban',
  image?: { path: string; name: string }
): void {
  void mcp.notification({
    method: 'notifications/claude/channel',
    params: {
      content: text || (image ? `(image from ${source})` : '(empty)'),
      meta: {
        chat_id: source,
        message_id: id,
        user: 'phone',
        source,
        ts: new Date().toISOString(),
        ...(image ? { file_path: image.path } : {}),
      },
    },
  })
  log(`← ${source}: ${text.slice(0, 60)}${image ? ` [+image: ${image.name}]` : ''}`)
  void (async () => {
    const reply = await bridgeToChica(id, text, image)
    if (reply) {
      broadcast({ type: 'reply', id: 'bridge-' + id, text: reply })
      logActivity({ ts: new Date().toISOString(), direction: 'out', source: 'chica-bridge', text: reply.slice(0, 100) })
      log(`→ bridge chica: ${reply.slice(0, 80)}`)
    }
  })()
}

// ── HTTP + WebSocket Server ─────────────────────────────────────────────────
function mime(ext: string) {
  const m: Record<string, string> = {
    '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png',
    '.gif': 'image/gif', '.webp': 'image/webp', '.mp3': 'audio/mpeg',
    '.mp4': 'video/mp4', '.pdf': 'application/pdf', '.txt': 'text/plain',
  }
  return m[ext] ?? 'application/octet-stream'
}

Bun.serve({
  port: PORT,
  hostname: '0.0.0.0',  // allow LAN connections from phone
  async fetch(req, server) {
    const url = new URL(req.url)

    // ── WebSocket upgrade ───────────────────────────────────────────────
    if (url.pathname === '/ws') {
      if (!checkAuth(req)) return unauthorized()
      if (server.upgrade(req)) return
      return new Response('upgrade failed', { status: 400 })
    }

    // ── Health check (no auth — just a ping) ─────────────────────────
    if (url.pathname === '/health') {
      return Response.json({
        status: 'ok',
        mode: 'channel',
        clients: clients.size,
        tts: !!ELEVENLABS_KEY,
        auth: 'required',
      })
    }

    // ── Local IP endpoint ─────────────────────────────────────────────
    if (url.pathname === '/local-ip') {
      const nets = networkInterfaces()
      const ips: string[] = []
      for (const name of Object.keys(nets)) {
        for (const net of nets[name] ?? []) {
          if (net.family === 'IPv4' && !net.internal) ips.push(net.address)
        }
      }
      return Response.json({ ips, preferred: ips[0] ?? 'unknown' })
    }

    // ── Token endpoint (localhost only — so user can grab it) ────────
    if (url.pathname === '/token') {
      const reqHost = req.headers.get('host') ?? ''
      const isLocal = reqHost.startsWith('localhost') || reqHost.startsWith('127.0.0.1')
      if (!isLocal) {
        return Response.json({ error: 'token only available from localhost' }, { status: 403 })
      }
      return Response.json({ token: CHANNEL_TOKEN })
    }

    // ── Serve files (TTS audio, attachments) ────────────────────────────
    if (url.pathname.startsWith('/files/')) {
      const f = url.pathname.slice(7)
      if (f.includes('..') || f.includes('/')) return new Response('bad', { status: 400 })
      try {
        return new Response(readFileSync(join(OUTBOX_DIR, f)), {
          headers: {
            'content-type': mime(extname(f).toLowerCase()),
            'access-control-allow-origin': '*',
          },
        })
      } catch {
        return new Response('404', { status: 404 })
      }
    }

    // ── Auth-protected endpoints ────────────────────────────────────────
    if (['/upload', '/message', '/files/'].some(p => url.pathname.startsWith(p)) && !checkAuth(req)) {
      return unauthorized()
    }

    // ── Image upload from iOS app ───────────────────────────────────────
    if (url.pathname === '/upload' && req.method === 'POST') {
      return (async () => {
        const form = await req.formData()
        const id = String(form.get('id') ?? nextId())
        const text = String(form.get('text') ?? '')
        const source = (String(form.get('source') ?? 'iphone')) as 'iphone' | 'rayban'
        const f = form.get('image') ?? form.get('file')

        let image: { path: string; name: string } | undefined
        if (f instanceof File && f.size > 0) {
          mkdirSync(INBOX_DIR, { recursive: true })
          const ext = extname(f.name).toLowerCase() || '.jpg'
          const path = join(INBOX_DIR, `${Date.now()}-${source}${ext}`)
          writeFileSync(path, Buffer.from(await f.arrayBuffer()))
          image = { path, name: f.name }
          log(`📷 saved ${source} image: ${path} (${(f.size / 1024).toFixed(0)}KB)`)
        }

        deliver(id, text, source, image)
        return new Response(null, { status: 204 })
      })()
    }

    // ── Text-only message via POST ──────────────────────────────────────
    if (url.pathname === '/message' && req.method === 'POST') {
      return (async () => {
        const body = await req.json() as { text?: string; source?: string; id?: string }
        const id = body.id ?? nextId()
        const source = (body.source ?? 'iphone') as 'iphone' | 'rayban'
        const text = body.text ?? ''
        deliver(id, text, source)
        logActivity({ ts: new Date().toISOString(), direction: 'in', source, text: text.slice(0, 100) })
        return Response.json({ ok: true, id, delivered_to: clients.size, clients: clients.size })
      })()
    }

    // ── Activity log ─────────────────────────────────────────────────────
    if (url.pathname === '/activity') {
      if (!checkAuth(req)) return unauthorized()
      return Response.json({ activity: activityLog })
    }

    // ── Send iMessage/SMS via AppleScript ──────────────────────────────
    if (url.pathname === '/send-sms' && req.method === 'POST') {
      if (!checkAuth(req)) return unauthorized()
      try {
        const body = await req.json() as { phone?: string; message?: string }
        if (!body.phone || !body.message) {
          return Response.json({ error: 'missing phone or message' }, { status: 400 })
        }
        // Support both phone numbers and email addresses (Apple ID)
        const recipient = body.phone.includes('@')
          ? body.phone.trim()  // email — use as-is
          : body.phone.replace(/[^0-9+]/g, '')  // phone — strip non-numeric
        const msg = body.message.replace(/\\/g, '\\\\').replace(/"/g, '\\"') // escape for AppleScript
        const script = `
          tell application "Messages"
            set targetService to 1st service whose service type = iMessage
            set targetBuddy to buddy "${recipient}" of targetService
            send "${msg}" to targetBuddy
          end tell
        `
        const proc = Bun.spawn(['osascript', '-e', script], { stderr: 'pipe', stdout: 'pipe' })
        const exitCode = await proc.exited
        if (exitCode === 0) {
          logActivity({ ts: new Date().toISOString(), direction: 'out', source: 'imessage', text: `→ ${recipient}: ${body.message.slice(0, 60)}` })
          return Response.json({ ok: true, method: 'imessage' })
        } else {
          const stderr = await new Response(proc.stderr).text()
          return Response.json({ ok: false, error: stderr.trim() || 'AppleScript failed' }, { status: 500 })
        }
      } catch (e) {
        return Response.json({ error: String(e) }, { status: 500 })
      }
    }

    // ── TTS direto (botão "ouvir" do PWA) ─────────────────────────────────
    if (url.pathname === '/tts' && req.method === 'POST') {
      return (async () => {
        const body = await req.json() as { text?: string }
        const text = (body.text ?? '').trim()
        if (!text) return Response.json({ error: 'missing text' }, { status: 400 })
        const audioUrl = await generateTTS(text)
        if (!audioUrl) return Response.json({ error: 'tts unavailable (check ElevenLabs key)' }, { status: 503 })
        const buf = readFileSync(join(OUTBOX_DIR, audioUrl.slice(7)))
        return new Response(buf, { headers: { 'content-type': 'audio/mpeg', 'access-control-allow-origin': '*' } })
      })()
    }

    // ── CORS preflight ──────────────────────────────────────────────────
    if (req.method === 'OPTIONS') {
      return new Response(null, {
        headers: {
          'access-control-allow-origin': '*',
          'access-control-allow-methods': 'GET, POST, OPTIONS',
          'access-control-allow-headers': 'content-type',
        },
      })
    }

    // ── Save ElevenLabs key ─────────────────────────────────────────────
    if (url.pathname === '/config/tts' && req.method === 'POST') {
      if (!checkAuth(req)) return unauthorized()
      try {
        const body = await req.json() as { key?: string }
        if (!body.key) return Response.json({ error: 'missing key' }, { status: 400 })
        mkdirSync(STATE_DIR, { recursive: true })
        // Read existing .env, update or add ELEVENLABS_API_KEY
        let envContent = ''
        try { envContent = readFileSync(ENV_FILE, 'utf8') } catch {}
        if (envContent.includes('ELEVENLABS_API_KEY=')) {
          envContent = envContent.replace(/ELEVENLABS_API_KEY=.*/, `ELEVENLABS_API_KEY=${body.key}`)
        } else {
          envContent += `\nELEVENLABS_API_KEY=${body.key}`
        }
        writeFileSync(ENV_FILE, envContent.trim() + '\n')
        // Update in-memory key immediately — no restart needed
        ELEVENLABS_KEY = body.key
        process.env.ELEVENLABS_API_KEY = body.key
        log(`🎙 ElevenLabs key updated (live, no restart needed)`)
        return Response.json({ ok: true, applied: true })
      } catch (e) {
        return Response.json({ error: String(e) }, { status: 500 })
      }
    }

    // ── Root: show status page ──────────────────────────────────────────
    if (url.pathname === '/') {
      try {
        const html = readFileSync(join(import.meta.dir, 'status.html'), 'utf8')
        return new Response(html, {
          headers: { 'content-type': 'text/html; charset=utf-8' },
        })
      } catch {
        return new Response('Status page not found', { status: 500 })
      }
    }

    // ── PWA: cliente de celular (câmera + mic, sem Xcode) ────────────────
    if (url.pathname === '/phone' || url.pathname === '/phone/') {
      try {
        return new Response(readFileSync(join(import.meta.dir, 'pwa.html'), 'utf8'), {
          headers: { 'content-type': 'text/html; charset=utf-8' },
        })
      } catch {
        return new Response('PWA page not found', { status: 500 })
      }
    }
    if (url.pathname === '/manifest.webmanifest') {
      try {
        return new Response(readFileSync(join(import.meta.dir, 'manifest.webmanifest'), 'utf8'), {
          headers: { 'content-type': 'application/manifest+json; charset=utf-8' },
        })
      } catch {
        return new Response('404', { status: 404 })
      }
    }
    if (url.pathname === '/sw.js') {
      try {
        return new Response(readFileSync(join(import.meta.dir, 'sw.js'), 'utf8'), {
          headers: { 'content-type': 'text/javascript; charset=utf-8' },
        })
      } catch {
        return new Response('404', { status: 404 })
      }
    }

    return new Response('404', { status: 404 })
  },

  websocket: {
    open: ws => {
      clients.add(ws)
      log(`📱 client connected (${clients.size} total)`)
      ws.send(JSON.stringify({ type: 'status', status: 'connected' }))
    },
    close: ws => {
      clients.delete(ws)
      log(`📱 client disconnected (${clients.size} total)`)
    },
    message: (_, raw) => {
      try {
        const msg = JSON.parse(String(raw)) as {
          id?: string
          text?: string
          source?: string
          image?: string  // base64
        }
        const id = msg.id ?? nextId()
        const source = (msg.source ?? 'iphone') as 'iphone' | 'rayban'

        // If image is included as base64, save to disk
        let image: { path: string; name: string } | undefined
        if (msg.image) {
          mkdirSync(INBOX_DIR, { recursive: true })
          const buf = Buffer.from(msg.image, 'base64')
          const path = join(INBOX_DIR, `${Date.now()}-${source}.jpg`)
          writeFileSync(path, buf)
          image = { path, name: `${source}-frame.jpg` }
          log(`📷 saved ${source} frame via WS (${(buf.length / 1024).toFixed(0)}KB)`)
        }

        if (msg.text?.trim() || image) {
          deliver(id, msg.text?.trim() ?? '', source, image)
        }
      } catch (e) {
        log(`WS parse error: ${e}`)
      }
    },
  },
})

log(`🚀 VisionClaude channel running on http://0.0.0.0:${PORT}`)
log(`   WebSocket: ws://localhost:${PORT}/ws`)
log(`   Health:    http://localhost:${PORT}/health`)
log(`   Upload:    POST http://localhost:${PORT}/upload`)
log(`   TTS:       ${ELEVENLABS_KEY ? '✅ ElevenLabs configured' : '❌ No ElevenLabs key'}`)
log(``)
log(`   🔐 Channel Token: ${CHANNEL_TOKEN}`)
log(`   Dashboard:  http://localhost:${PORT}`)
log(`   Enter token in iOS app → Settings → Channel Token`)

// Auto-open dashboard in default browser (cross-platform: macOS, Windows, Linux)
const dashUrl = `http://localhost:${PORT}`
if (process.platform === 'win32') {
  Bun.spawn(['cmd', '/c', 'start', '', dashUrl], { stdout: 'ignore', stderr: 'ignore' })
} else if (process.platform === 'darwin') {
  Bun.spawn(['open', dashUrl], { stdout: 'ignore', stderr: 'ignore' })
} else {
  Bun.spawn(['xdg-open', dashUrl], { stdout: 'ignore', stderr: 'ignore' })
}
