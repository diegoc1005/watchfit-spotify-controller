// Puente P2P v2 para Huawei Lite Wearable (Watch Fit 5)
// Cuando descargues el SDK JS oficial de Huawei Wear Engine (wearengine.js),
// cópialo en `common/wearengine.js` y descomenta la línea de import.

// import { P2pClient, Message, Builder } from './wearengine.js';

const PHONE_PKG_NAME = 'com.watchfit.spotifycontroller';
const PHONE_FINGERPRINT = 'E4DAA0456D33754224453582036415E883CC8701401EB4D8E416C275312CA8D8';

let p2pClient = null;
let isPreviewFallback = true;

function initClient() {
  if (p2pClient) return p2pClient;
  try {
    if (typeof P2pClient !== 'undefined') {
      p2pClient = new P2pClient();
      p2pClient.setPeerPkgName(PHONE_PKG_NAME);
      p2pClient.setPeerFingerPrint(PHONE_FINGERPRINT);
      isPreviewFallback = false;
    }
  } catch (e) {
    console.error('WearEngine init fallback (Previewer mode): ' + JSON.stringify(e));
    isPreviewFallback = true;
  }
  return p2pClient;
}

export function isPreviewMode() {
  initClient();
  return isPreviewFallback;
}

export function registerPhoneReceiver(onJsonMessage, onStatus) {
  const client = initClient();
  if (!client || isPreviewFallback) {
    if (onStatus) onStatus('Previewer');
    return;
  }

  client.registerReceiver({
    onSuccess: function () {
      if (onStatus) onStatus('Conectado');
    },
    onFailure: function () {
      if (onStatus) onStatus('Error P2P');
    },
    onReceiveMessage: function (data) {
      if (!data) return;
      try {
        const text = typeof data === 'string' ? data : (data.data || '');
        const parsed = JSON.parse(text);
        if (onJsonMessage) onJsonMessage(parsed);
      } catch (err) {
        console.error('JSON parse error from phone: ' + JSON.stringify(err));
      }
    }
  });
}

export function unregisterPhoneReceiver() {
  if (p2pClient && !isPreviewFallback) {
    p2pClient.unregisterReceiver({
      onSuccess: function () {},
      onFailure: function () {}
    });
  }
}

export function sendCommandToPhone(cmd, extra, onSuccess, onFailure) {
  const payloadObj = { cmd: cmd };
  if (extra && typeof extra === 'object') {
    for (const k in extra) {
      if (Object.prototype.hasOwnProperty.call(extra, k)) {
        payloadObj[k] = extra[k];
      }
    }
  }
  const payload = JSON.stringify(payloadObj);
  const client = initClient();

  if (!client || isPreviewFallback) {
    console.info('[Previewer] Simulated send -> ' + payload);
    if (onSuccess) onSuccess();
    return;
  }

  try {
    const builder = new Builder();
    builder.setDescription(payload);

    const message = new Message();
    message.builder = builder;

    client.send(message, {
      onSuccess: function () {
        if (onSuccess) onSuccess();
      },
      onFailure: function () {
        if (onFailure) onFailure('Fallo al enviar');
      },
      onProgress: function () {}
    });
  } catch (e) {
    if (onFailure) onFailure('Excepcion P2P');
  }
}
