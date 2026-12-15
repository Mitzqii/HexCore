# HEX·CORE — menu hexagonal flutuante  ·  Mitz 7k

Botão hexagonal flutuante (tipo AssistiveTouch) que abre um menu em colmeia com estética HUD cyberpunk.

## Compilar (GitHub Actions)
1. Crie um repositório (ex.: `mitzqii/HexCore`) e suba esta pasta inteira (incluindo `.github/` e `gradlew`).
2. Aba **Actions** → "Build APK" roda sozinho a cada push (ou rode manual em *Run workflow*).
3. Baixe o artefato **HexCore-apk** → instale o `app-release.apk`.

A chave de assinatura (`app/hexcore.keystore`) é fixa, então os próximos builds atualizam por cima sem desinstalar.
É chave de app pessoal; não use para publicar na Play Store.

## Primeiro uso
1. Abra o HEX·CORE → **CONCEDER** (câmera, microfone, notificações, Bluetooth).
2. **ATIVAR** → Acessibilidade → HEX·CORE → ligar.
   - Android 13+: se vier cinza/bloqueado, Info do app ▸ ⋮ ▸ *Permitir configurações restritas* e tente de novo.
3. O hexágono aparece na borda. Toque = menu. Arraste = move (gruda na borda). Segure = configurações.

## No menu
- Toque fora ou no núcleo = fecha. Segure um hex = edita ele. Segure o núcleo = configurações.
- Anel interno (6) + anel externo (12) = 18 slots: ação rápida, app, info (RAM/armazenamento/bateria) ou vazio.

## O que o Android deixa (e não deixa)
| Ação | Comportamento |
|---|---|
| Print | direto (via acessibilidade), esconde o botão antes |
| Lanterna | liga/desliga direto, menu mostra ON |
| Foto rápida | tira e salva em `Pictures/HexCore` sem abrir câmera |
| Gravador | grava em `Recordings/HexCore` (Android 12+) ou `Music/HexCore`; toque de novo pra parar |
| Bluetooth | direto no Android 10–12; 13+ pede confirmação / abre o painel |
| Wi-Fi | abre o painel rápido do sistema (Android 10+ proíbe apps de alternar) |
| Modo avião / Roteador | abre a tela certa (bloqueado pra apps sem root) |
| Bloquear / Notificações / Recentes | direto |
