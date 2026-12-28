// Puente P2P v2 real con HUAWEI Wear Engine SDK (Lite Wearable)
import { P2pClient, Message, Builder } from './wearengine.js';

var PHONE_PKG_NAME = 'com.watchfit.spotifycontroller';
var PHONE_FINGERPRINT = 'E4DAA0456D33754224453582036415E883CC8701401EB4D8E416C275312CA8D8';

var p2pClient = null;
var previewFallback = false;

function initClient() {
  if (p2pClient) return p2pClient;
  try {
    p2pClient = new P2pClient();
    if (!p2pClient || !p2pClient.version || p2pClient.version < 300) {
      previewFallback = true;
      return p2pClient;
    }
    p2pClient.setPeerPkgName(PHONE_PKG_NAME);
    p2pClient.setPeerFingerPrint(PHONE_FINGERPRINT);
    previewFallback = false;
  } catch (e) {
    console.error('WearEngine init fallback (Previewer): ' + JSON.stringify(e));
    previewFallback = true;
  }
  return p2pClient;
}

export function isPreviewMode() {
  initClient();
  return previewFallback;
}

export function registerPhoneReceiver(onJsonMessage, onStatus, onFileReceived) {
  var client = initClient();
  if (!client || previewFallback) {
    if (onStatus) onStatus('Previewer');
    return;
  }

  try {
    client.registerReceiver({
      onSuccess: function () {
        if (onStatus) onStatus('Conectado');
      },
      onFailure: function () {
        if (onStatus) onStatus('Error P2P');
      },
      onReceiveMessage: function (data) {
        if (!data) return;
        if (data.isFileType && data.name) {
          var path = data.name;
          if (path.indexOf('internal://') !== 0 && path.indexOf('/') !== 0) {
            path = 'internal://app/' + path;
          }
          if (onFileReceived) onFileReceived(path);
          return;
        }
        try {
          var text = typeof data === 'string' ? data : (data.message || data.data || '');
          if (!text) return;
          var parsed = JSON.parse(text);
          if (onJsonMessage) onJsonMessage(parsed);
        } catch (err) {
          console.error('JSON parse error from phone: ' + JSON.stringify(err));
        }
      }
    });
  } catch (e) {
    console.error('registerReceiver error: ' + JSON.stringify(e));
    previewFallback = true;
    if (onStatus) onStatus('Previewer');
  }
}

export function unregisterPhoneReceiver() {
  if (p2pClient && !previewFallback) {
    try {
      p2pClient.unregisterReceiver({
        onSuccess: function () {},
        onFailure: function () {}
      });
    } catch (e) {}
  }
}

export function sendCommandToPhone(cmd, extra, onSuccess, onFailure) {
  var payloadObj = { cmd: cmd };
  if (extra && typeof extra === 'object') {
    for (var k in extra) {
      if (Object.prototype.hasOwnProperty.call(extra, k)) {
        payloadObj[k] = extra[k];
      }
    }
  }
  var payload = JSON.stringify(payloadObj);
  var client = initClient();

  if (!client || previewFallback) {
    console.info('[Previewer] Simulated send -> ' + payload);
    if (onSuccess) onSuccess();
    return;
  }

  try {
    var builder = new Builder();
    builder.setDescription(payload);

    var message = new Message();
    message.builder = builder;

    client.send(message, {
      onSuccess: function () {
        if (onSuccess) onSuccess();
      },
      onFailure: function () {
        if (onFailure) onFailure('Fallo al enviar');
      },
      onSendResult: function (res) {
        if (res && res.code === 206 && onFailure) {
          onFailure('Error P2P 206');
        }
      },
      onSendProgress: function () {}
    });
  } catch (e) {
    if (onFailure) onFailure('Excepcion P2P');
  }
}
