# Proveedores de IA: OpenCode, Grok, OpenAI y Claude

VoiceFlow Android usa la IA **solo para texto**. El audio se transcribe en el dispositivo con
Whisper y nunca se envía. Cuando la IA está activada, cada dictado o edición de selección hace
**una petición HTTPS** al proveedor configurado y recibe el texto corregido o editado.

La app incluye cuatro presets y permite editar el endpoint y el modelo:

| Proveedor | Endpoint | Modelo de ejemplo | Dónde obtener la clave | Notas |
|---|---|---|---|---|
| **OpenCode Go** | `https://opencode.ai/inference/go` | `glm-5.3-flash` | <https://opencode.ai/console> | Requiere plan **Go** en el workspace de la clave. La app añade `x-opencode-session` y `reasoning_effort: none`. |
| **xAI Grok** | `https://api.x.ai/v1` | `grok-4.7` | <https://console.x.ai> | API compatible con OpenAI Chat Completions. |
| **OpenAI** | `https://api.openai.com/v1` | `gpt-5.6-luna` | <https://platform.openai.com/api-keys> | API compatible con OpenAI Chat Completions. |
| **Anthropic Claude** | `https://api.anthropic.com/v1` | `claude-sonnet-4-6` | <https://console.anthropic.com/settings/keys> | **No** es OpenAI-compatible: usa Messages API, `x-api-key` y `anthropic-version`. La app lo soporta de forma nativa. |

> Los IDs de modelo cambian con frecuencia. Usa **Ver modelos del proveedor** en la app y elige
> el ID real que devuelve tu cuenta. Los de la tabla son solo puntos de partida.

## Configuración paso a paso

1. Abre VoiceFlow Spike.
2. En **Corrección IA**, activa el interruptor.
3. Elige el proveedor con los chips: **OpenCode**, **Grok**, **OpenAI** o **Claude**.
   El endpoint y el modelo se rellenan automáticamente; puedes cambiarlos.
4. Pega la API key en el campo correspondiente.
5. Pulsa **Guardar**. La clave se cifra con Android Keystore.
6. Pulsa **Ver modelos del proveedor** y selecciona el modelo que quieras usar.
   Si el proveedor no expone catálogo o la petición falla, escribe el ID manualmente.
7. Pulsa **Probar IA**. Debe responder con una corrección de ejemplo en pocos segundos.
   La app incluye **Guía de configuración y modelos** junto a los chips, con los pasos y el enlace
   a la web del proveedor.
8. Dicta o selecciona texto y usa el micro como siempre.

Cada proveedor guarda su propia clave. Puedes cambiar de chip sin volver a escribir las demás;
**Borrar clave** elimina solo la del proveedor seleccionado.

## OpenCode Go

- Necesita una clave creada en el **workspace que tenga el plan Go activo**.
- Endpoint por defecto: `https://opencode.ai/inference/go`.
- La app construye la ruta `.../openai/v1/chat/completions` y añade:
  - `x-opencode-session` estable;
  - `reasoning_effort: "none"`, porque los modelos de razonamiento pueden gastar todo el
    presupuesto y devolver `content: null`.
- Si `/usage` devuelve **403**, la clave es válida pero el workspace no tiene Go. Elige otro
  workspace en <https://opencode.ai/console> o crea una clave allí.

## xAI Grok

- Crea una clave en <https://console.x.ai>.
- Endpoint: `https://api.x.ai/v1`.
- Modelo de ejemplo: `grok-4.7` (la familia incluye `grok-4.6` y `grok-4.5`).
- Usa el formato OpenAI: `Authorization: Bearer <clave>` y `POST /chat/completions`.
- La app no envía cabeceras específicas de OpenCode.

## OpenAI

- Crea una clave en <https://platform.openai.com/api-keys>.
- Endpoint: `https://api.openai.com/v1`.
- Modelo de ejemplo: `gpt-5.6-luna` (coste-optimizado). Para más calidad puedes probar
  `gpt-6.1-sol` o `gpt-6-astra`, según tu cuenta y presupuesto.
- Usa `POST /v1/chat/completions` con `max_tokens`.
- Si un modelo rechaza `max_tokens` o temperatura, elige otro modelo o consulta su documentación;
  la app no envía temperatura para no romper modelos de razonamiento.

## Anthropic Claude

- Crea una clave en <https://console.anthropic.com/settings/keys>.
- Endpoint: `https://api.anthropic.com/v1`.
- Modelos de ejemplo: `claude-sonnet-4-6`, `claude-opus-4-8`, `claude-haiku-4-5-20251001`.
- La app usa la **Messages API**:
  - `POST /v1/messages`;
  - cabeceras `x-api-key` y `anthropic-version: 2023-06-01`;
  - `system` separado de `messages`;
  - respuesta `content[]` con bloques `type: "text"`.
- No uses un endpoint de OpenAI con una clave de Anthropic: son protocolos distintos. El preset
  **Claude** ya configura el endpoint correcto.

## Qué modelo elegir para dictado

Para corrección de dictado se busca **latencia baja y coste bajo**, no razonamiento profundo:

| Proveedor | Opción equilibrada | Alternativa barata/rápida |
|---|---|---|
| OpenCode | `glm-5.3-flash` | otro `*-flash` del catálogo |
| Grok | `grok-4.7` | `grok-4.6` / `grok-4.5` |
| OpenAI | `gpt-5.6-luna` | `gpt-5.4-mini` si está disponible |
| Claude | `claude-sonnet-4-6` | `claude-haiku-4-5-20251001` |

La edición de selección (traducir, mejorar redacción, acortar) puede beneficiarse de un modelo
más capaz porque la latencia importa menos. Puedes cambiar de modelo sin cambiar de clave.

## Consistencia del texto

- El prompt de dictado es el mismo **Clarity** que usa Windows.
- La edición de selección **conserva el idioma y la variedad regional del texto seleccionado**, no el
  idioma configurado para el ASR. Solo traduce cuando la instrucción lo pide explícitamente.
- La app pide `temperature: 0` para reducir variaciones. Si un modelo de razonamiento rechaza ese
  parámetro, reintenta automáticamente sin temperatura.
- El mensaje de usuario termina con un contrato explícito: devolver **solo** el texto, sin
  preámbulo, notas, Markdown, comillas ni una segunda versión. (Ese recordatorio va en el
  system prompt; añadirlo otra vez al mensaje de usuario hacía que `glm-5.3-flash` dejara de
  aplicar autocorrecciones.)
- Solo se envían los términos del vocabulario que aparecen o suenan en el texto (máx. 30).
- Aun así, los modelos son probabilísticos: la misma entrada puede variar ligeramente entre
  proveedores, modelos o versiones. Para máxima estabilidad usa el mismo proveedor y modelo, y
  prefiere modelos de corrección rápidos frente a modelos de razonamiento profundo.

## Privacidad y seguridad

- **El audio nunca sale del dispositivo.** Solo se envía el texto reconocido o seleccionado.
- La app exige **HTTPS**; rechaza endpoints `http://`.
- Cada clave se guarda cifrada con **Android Keystore AES-256-GCM**, separada por proveedor.
- Las claves no se escriben en logcat ni en la pantalla de log.
- En apps de banca/pagos/seguridad la burbuja se oculta y no se llama a la IA.
- En campos de contraseña no se lee el texto ni se envía nada.
- Si la IA falla, tarda o devuelve vacío:
  - en dictado se inserta el texto crudo de Whisper;
  - en edición de selección **no se toca** el texto original.

## Costes y límites

- Cada dictado con IA y cada edición de selección consumen **una petición** (los textos largos
  pueden dividirse en varias).
- El proveedor factura según su tarifa; OpenCode Go funciona con suscripción, Grok/OpenAI/Claude
  suelen ser pago por uso.
- Los límites de velocidad y el saldo son de tu cuenta, no de VoiceFlow.
- La app usa timeout de 20 s y `max_tokens` de 1024 para dictado y 3072 para edición.

## Solución de problemas

| Síntoma | Causa probable | Solución |
|---|---|---|
| `401` / `invalid api key` | Clave incorrecta, revocada o de otro proveedor | Borra la clave y pega la del proveedor seleccionado. |
| `403` / `subscription required` | OpenCode sin plan Go o cuenta sin permiso | Usa el workspace con Go o cambia de proveedor. |
| `404` / `model not found` | ID de modelo obsoleto o mal escrito | Pulsa **Ver modelos** y elige el ID actual. |
| `429` | Límite de velocidad o cuota | Espera, revisa el saldo o usa otro modelo. |
| Timeout / error de red | Sin conexión, DNS, firewall o endpoint mal escrito | Comprueba el endpoint HTTPS y la conexión. |
| Respuesta vacía | Modelo de razonamiento sin presupuesto o filtro | Prueba otro modelo; en OpenCode se envía `reasoning_effort: none`. |
| «El endpoint debe usar HTTPS» | Endpoint `http://` o mal formado | Usa `https://...`. |
| «Sin clave de API» | No hay clave para el proveedor actual | Pega la clave y pulsa **Guardar**. |
