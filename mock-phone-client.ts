// Mock do app de celular: conecta no canal, manda texto + frame de câmera
const TOKEN = process.env.VISIONCLAUDE_TOKEN ?? 'ba400104a22e494170eb07acf73e4be4'
const ws = new WebSocket(`ws://localhost:18790/ws?token=${TOKEN}`)

ws.onopen = () => console.log('[mock] OPEN — autenticado via ?token=')
ws.onmessage = (e) => {
  console.log('[mock] RECV:', String(e.data))
  if (String(e.data).includes('connected')) {
    // JPEG 1x1 mínimo — simula frame de câmera do iPhone
    const jpeg = '/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/wAALCAABAAEBAREA/8QAFAABAAAAAAAAAAAAAAAAAAAACf/EABQQAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQEAAD8AVN//2Q=='
    ws.send(JSON.stringify({ id: 'test-1', text: 'o que estou vendo?', source: 'iphone', image: jpeg }))
    console.log('[mock] SENT: texto + frame base64')
  }
}
ws.onerror = (e) => console.log('[mock] ERROR', String((e as any).message ?? e))
setTimeout(() => { ws.close(); console.log('[mock] fim'); process.exit(0) }, 1500)