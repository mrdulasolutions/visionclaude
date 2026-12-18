
## Tests & Bridge (GOAL 4,6→4,8)

- `bun test` (test/channel.test.ts): **8/8** — health+tts, phone/manifest/sw, auth 401, token localhost, /tts audio/mpeg, /message 200+ok, **E2E bus canal→CHICA** (ws → /api/chica-v2/erp-turn :8125 → reply broadcast, 8,1s) + **E2E frame real** (captura PIL 1920x1080 → WS → bridge → reply, 1,2s). Tests iOS/Swift: sem toolchain swift no Win11 (where swift vazio) — mock client TS + E2E PWA cobrem o contrato do app.
- Bridge: `VISIONCLAUDE_BRIDGE_CHICA` (default http://localhost:8125, `off` desliga) — cada mensagem do phone/Ray-Ban vira turno da CHICA autônoma e a reply volta no broadcast do canal.
- Portas reais: API erp = :8125 (:8123 é o SPA Angular); contrato docs/openapi.json no repo CHICA.
