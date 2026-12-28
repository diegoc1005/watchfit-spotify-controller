# Protocolo de Comunicación — Watch Fit 5 ↔ Android Companion (v2)

Todos los mensajes se envían como cadenas **JSON en UTF-8** usando **HUAWEI Wear Engine P2P** (`P2pClient`).
Los payloads se mantienen compactos para minimizar latencia Bluetooth y consumo de memoria en Lite Wearable.

---

## 1. Mensajes del Reloj → Teléfono (`WatchCommand`)

```json
{ "cmd": "PLAY_PAUSE" }
```

| `cmd` | Campos extra | Acción en el teléfono | Respuesta esperada |
| :--- | :--- | :--- | :--- |
| `PING` | — | Comprueba puente P2P | `PONG` |
| `SYNC` | — | Consulta `GET /v1/me/player` | `STATE` |
| `PLAY_PAUSE` | — | Alterna reproducción | `STATE` |
| `NEXT` | — | Siguiente canción | `STATE` |
| `PREV` | — | Canción anterior | `STATE` |
| `VOL_UP` | — | Sube volumen (+10%) | `STATE` |
| `VOL_DOWN` | — | Baja volumen (-10%) | `STATE` |
| `LIKE` | — | Alterna "Me gusta" (♥) en la canción actual | `STATE` |
| `GET_PLAYLISTS` | — | Obtiene top 6 playlists del usuario | `PLAYLISTS` |
| `PLAY_PLAYLIST` | `"uri": "spotify:playlist:..."` | Reproduce la playlist seleccionada | `STATE` |

---

## 2. Mensajes del Teléfono → Reloj (`PhoneMessage`)

### Estado de reproducción (`STATE`)
```json
{
  "type": "STATE",
  "track": "Bohemian Rhapsody",
  "artist": "Queen",
  "playing": true,
  "volume": 65,
  "liked": true,
  "status": "OK"
}
```

### Lista compacta de playlists (`PLAYLISTS`)
```json
{
  "type": "PLAYLISTS",
  "items": [
    { "n": "Gym Hits", "u": "spotify:playlist:..." },
    { "n": "Chill Vibes", "u": "spotify:playlist:..." }
  ]
}
```
*(Claves cortas `n` = nombre truncado a 20 chars, `u` = URI, máx. 6 elementos para mantener el paquete ligero en Lite Wearable).*

### Respuesta a Ping (`PONG`) y Error (`ERROR`)
```json
{ "type": "PONG", "status": "OK" }
{ "type": "ERROR", "message": "Not logged in" }
```
