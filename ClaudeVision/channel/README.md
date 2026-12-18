
## Tests & Bridge (GOAL 4,6→4,8)

- `bun test` (test/channel.test.ts): **7/7** — health+tts, phone/manifest/sw, auth 401, token localhost, /tts audio/mpeg, /message 200+ok, **E2E bus canal→CHICA** (ws → /api/chica-v2/erp-turn :8125 → reply broadcast, 4,3s).
- Bridge: `VISIONCLAUDE_BRIDGE_CHICA` (default http://localhost:8125, `off` desliga) — cada mensagem do phone/Ray-Ban vira turno da CHICA autônoma e a reply volta no broadcast do canal.
- Portas reais: API erp = :8125 (:8123 é o SPA Angular); contrato docs/openapi.json no repo CHICA.
