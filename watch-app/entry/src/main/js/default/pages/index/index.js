import app from '@system.app';
import {
  isPreviewMode,
  registerPhoneReceiver,
  unregisterPhoneReceiver,
  sendCommandToPhone
} from '../../common/wearengine_client.js';

function pad2(n) {
  return n < 10 ? ('0' + n) : ('' + n);
}

function formatSec(sec) {
  var safe = sec > 0 ? Math.floor(sec) : 0;
  var m = Math.floor(safe / 60);
  var s = safe % 60;
  return m + ':' + pad2(s);
}

export default {
  data: {
    clockText: '15:38',
    statusText: 'CONECTANDO',
    statusColor: '#1db954',
    coverSrc: '/common/cover_default.png',
    track: 'WatchFit Spotify',
    artist: 'Abre la app en Android',
    playing: false,
    playIconSrc: '/common/ic_play_btn.png',
    liked: false,
    likeIconSrc: '/common/ic_like_off.png',
    volume: 60,
    volumeLabel: '60%',
    volumePercent: 60,
    volFillHeight: '168px',
    progressSec: 42,
    durationSec: 215,
    progressPercent: 20,
    progressText: '0:42',
    durationText: '3:35',
    shuffle: false,
    shuffleLabel: 'Mix: OFF',
    shuffleBg: '#161b26',
    shuffleColor: '#f8fafc',
    repeatMode: 'off',
    repeatLabel: 'Rep: OFF',
    repeatBg: '#161b26',
    repeatColor: '#f8fafc',

    // Navigation state
    isPlayerView: true,
    isVolumeView: false,
    isLyricsView: false,
    isMenuView: false,
    isListView: false,
    isControlsView: false,
    isSearchView: false,

    // Crown page navigation & side dots indicator
    crownPageVal: 50,
    showPageDots: false,
    dot1Height: '26px',
    dot1Color: '#1db954',
    dot2Height: '8px',
    dot2Color: '#475264',

    // Search state
    searchQuery: '',
    searchDisplay: 'Escribe canción o artista...',
    isNumericKb: false,
    kbModeLabel: '123',

    // Synced lyrics state
    lyricPrev: 'I been tryna call',
    lyricCurr: 'I been on my own for long enough',
    lyricNext: 'Maybe you can show me how to love',

    // Dynamic list state
    listKind: 'playlist',
    listTitle: 'Playlists',
    listIconSrc: '/common/ic_playlists.png',
    listItems: [
      { n: 'Cargando...', u: '' }
    ]
  },

  timerId: null,
  volDebounceId: null,
  seekDebounceId: null,
  dotsHideTimerId: null,
  crownFocusTimer1: null,
  crownFocusTimer2: null,
  activeCrownRef: null,
  crownCooldownUntil: 0,
  lastCrownVal: 50,
  lastVolTouchMs: 0,
  isSeekingUntil: 0,
  lyricTickCounter: 0,

  onShow() {
    this.focusCrownForCurrentView();
    if (this.isPlayerView || this.isLyricsView) {
      this.flashPageDots();
    }
  },

  onHide() {
    this.releaseCurrentCrownFocus();
  },

  flashPageDots() {
    if (!this.isPlayerView && !this.isLyricsView) {
      this.showPageDots = false;
      return;
    }
    this.dot1Height = this.isPlayerView ? '26px' : '8px';
    this.dot1Color = this.isPlayerView ? '#1db954' : '#475264';
    this.dot2Height = this.isLyricsView ? '26px' : '8px';
    this.dot2Color = this.isLyricsView ? '#1db954' : '#475264';
    this.showPageDots = true;

    var self = this;
    if (this.dotsHideTimerId) clearTimeout(this.dotsHideTimerId);
    this.dotsHideTimerId = setTimeout(function () {
      self.showPageDots = false;
    }, 1800);
  },

  onGlobalCrownChange(e) {
    if (!e || typeof e.value !== 'number') return;
    var val = e.value;

    if (this.isVolumeView) {
      this.lastCrownVal = val;
      this.updateVolumeCapsule(val);
      var targetVal = this.volume;
      var self = this;
      if (this.volDebounceId) clearTimeout(this.volDebounceId);
      this.volDebounceId = setTimeout(function () {
        self.dispatchCommand('VOL_SET', { val: targetVal });
      }, 220);
      return;
    }

    var delta = val - this.lastCrownVal;
    this.lastCrownVal = val;
    if (delta === 0) return;

    if (this.isPlayerView || this.isLyricsView) {
      this.flashPageDots();
      var now = Date.now();
      if (now < this.crownCooldownUntil) return;

      if (this.isPlayerView && delta < 0) {
        this.crownCooldownUntil = now + 400;
        var selfDown = this;
        setTimeout(function () {
          selfDown.openLyrics();
        }, 16);
      } else if (this.isLyricsView && delta > 0) {
        this.crownCooldownUntil = now + 400;
        var selfUp = this;
        setTimeout(function () {
          selfUp.openPlayer();
        }, 16);
      }
    }
  },

  releaseCurrentCrownFocus() {
    if (this.crownFocusTimer1) {
      clearTimeout(this.crownFocusTimer1);
      this.crownFocusTimer1 = null;
    }
    if (this.crownFocusTimer2) {
      clearTimeout(this.crownFocusTimer2);
      this.crownFocusTimer2 = null;
    }
    if (!this.activeCrownRef) return;
    try {
      var el = this.$refs && this.$refs[this.activeCrownRef];
      if (el && el.rotation) {
        el.rotation({ focus: false });
      }
    } catch (e) {}
    this.activeCrownRef = null;
  },

  focusCrownForCurrentView() {
    var self = this;
    var applyFocus = function () {
      try {
        var targetRef = null;
        if (self.isPlayerView || self.isLyricsView || self.isVolumeView) {
          targetRef = 'globalCrownSlider';
        } else if (self.isMenuView) {
          targetRef = 'menuList';
        } else if (self.isListView) {
          targetRef = 'dynamicList';
        }
        if (!targetRef) return;
        if (self.activeCrownRef && self.activeCrownRef !== targetRef) {
          try {
            var prevEl = self.$refs && self.$refs[self.activeCrownRef];
            if (prevEl && prevEl.rotation) prevEl.rotation({ focus: false });
          } catch (e1) {}
        }
        var el = self.$refs && self.$refs[targetRef];
        if (el && el.rotation) {
          el.rotation({ focus: true });
          self.activeCrownRef = targetRef;
        }
      } catch (e) {}
    };
    this.crownFocusTimer1 = setTimeout(applyFocus, 120);
    this.crownFocusTimer2 = setTimeout(applyFocus, 320);
  },

  onSwipe(e) {
    if (!e || !e.direction) return;

    // Deslizar hacia arriba desde el reproductor abre la letra (como en Spotify móvil)
    if (e.direction === 'up' && this.isPlayerView) {
      this.openLyrics();
      return;
    }

    // Deslizar hacia abajo desde la letra regresa al reproductor
    if (e.direction === 'down' && this.isLyricsView) {
      this.openPlayer();
      return;
    }

    // Deslizar izquierda -> derecha retrocede / sale de la app
    if (e.direction === 'right') {
      if (Date.now() < this.isSeekingUntil) return;
      if (this.isListView || this.isControlsView || this.isSearchView) {
        this.openMenu();
      } else if (this.isMenuView || this.isLyricsView || this.isVolumeView) {
        this.openPlayer();
      } else {
        try {
          app.terminate();
        } catch (err) {}
      }
    }
  },

  onInit() {
    var self = this;
    this.updateClock();
    this.updateProgressLabels();
    this.updateVolumeCapsule(this.volume);

    registerPhoneReceiver(
      function (msg) { self.handlePhoneMessage(msg); },
      function (status) {
        self.statusText = status.toUpperCase();
        self.statusColor = status === 'Error P2P' ? '#f59e0b' : '#1db954';
      },
      function (filePath) {
        if (filePath) {
          self.coverSrc = filePath;
        }
      }
    );

    if (isPreviewMode()) {
      this.statusText = 'PREVIEW';
      this.track = 'Weight of Love';
      this.artist = 'The Black Keys';
      this.playing = true;
      this.playIconSrc = '/common/ic_pause_btn.png';
      this.liked = true;
      this.likeIconSrc = '/common/ic_like_on.png';
    } else {
      this.dispatchCommand('SYNC');
    }

    this.timerId = setInterval(function () {
      self.updateClock();
      if (self.playing && self.durationSec > 0 && self.progressSec < self.durationSec) {
        self.progressSec = self.progressSec + 1;
        self.updateProgressLabels();
      }
      if (self.isLyricsView && self.playing && !isPreviewMode()) {
        self.lyricTickCounter = self.lyricTickCounter + 1;
        if (self.lyricTickCounter >= 3) {
          self.lyricTickCounter = 0;
          self.dispatchCommand('GET_LYRIC');
        }
      } else {
        self.lyricTickCounter = 0;
      }
    }, 1000);
  },

  onDestroy() {
    if (this.timerId) {
      clearInterval(this.timerId);
      this.timerId = null;
    }
    if (this.volDebounceId) {
      clearTimeout(this.volDebounceId);
      this.volDebounceId = null;
    }
    if (this.seekDebounceId) {
      clearTimeout(this.seekDebounceId);
      this.seekDebounceId = null;
    }
    if (this.dotsHideTimerId) {
      clearTimeout(this.dotsHideTimerId);
      this.dotsHideTimerId = null;
    }
    this.releaseCurrentCrownFocus();
    unregisterPhoneReceiver();
  },

  updateClock() {
    var d = new Date();
    this.clockText = pad2(d.getHours()) + ':' + pad2(d.getMinutes());
  },

  updateProgressLabels() {
    this.progressText = formatSec(this.progressSec);
    this.durationText = formatSec(this.durationSec);
    if (this.durationSec > 0) {
      var pct = Math.floor((this.progressSec * 100) / this.durationSec);
      this.progressPercent = pct > 100 ? 100 : (pct < 0 ? 0 : pct);
    } else {
      this.progressPercent = 0;
    }
  },

  updateVolumeCapsule(val) {
    var safe = val < 0 ? 0 : (val > 100 ? 100 : Math.floor(val));
    this.volume = safe;
    this.volumePercent = safe;
    this.volumeLabel = safe + '%';
    this.volFillHeight = Math.floor((safe * 310) / 100) + 'px';
  },

  applyShuffleRepeatStyles() {
    this.shuffleLabel = this.shuffle ? 'Mix: ON' : 'Mix: OFF';
    this.shuffleBg = this.shuffle ? '#143622' : '#161b26';
    this.shuffleColor = this.shuffle ? '#1db954' : '#f8fafc';

    if (this.repeatMode === 'context') {
      this.repeatLabel = 'Rep: Lista';
      this.repeatBg = '#143622';
      this.repeatColor = '#1db954';
    } else if (this.repeatMode === 'track') {
      this.repeatLabel = 'Rep: 1';
      this.repeatBg = '#143622';
      this.repeatColor = '#1db954';
    } else {
      this.repeatLabel = 'Rep: OFF';
      this.repeatBg = '#161b26';
      this.repeatColor = '#f8fafc';
    }
  },

  handlePhoneMessage(msg) {
    if (!msg || !msg.type) return;

    if (msg.type === 'PONG') {
      this.statusText = 'CONECTADO';
      this.statusColor = '#1db954';
      return;
    }

    if (msg.type === 'ERROR') {
      this.statusText = msg.message || 'ERROR';
      this.statusColor = '#f59e0b';
      return;
    }

    if (msg.type === 'LYRIC') {
      this.lyricPrev = msg.p || '';
      this.lyricCurr = msg.c || 'Letra no disponible';
      this.lyricNext = msg.n || '';
      return;
    }

    if (msg.type === 'LIST' && msg.items) {
      this.listKind = msg.kind || this.listKind;
      this.listItems = msg.items.length > 0
        ? msg.items
        : [{ n: 'Sin elementos', u: '' }];
      return;
    }

    if (msg.type === 'STATE') {
      this.track = msg.track || 'Sin canción';
      this.artist = msg.artist || '';
      this.playing = Boolean(msg.playing);
      this.playIconSrc = this.playing ? '/common/ic_pause_btn.png' : '/common/ic_play_btn.png';
      this.liked = Boolean(msg.liked);
      this.likeIconSrc = this.liked ? '/common/ic_like_on.png' : '/common/ic_like_off.png';

      if (typeof msg.volume === 'number' && msg.volume >= 0) {
        this.updateVolumeCapsule(msg.volume);
      }

      if (typeof msg.prog === 'number') this.progressSec = msg.prog;
      if (typeof msg.dur === 'number') this.durationSec = msg.dur;
      this.updateProgressLabels();

      this.shuffle = Boolean(msg.shuf);
      this.repeatMode = msg.rep || 'off';
      this.applyShuffleRepeatStyles();

      if (msg.status === 'OK') {
        this.statusText = this.playing ? 'REPRODUCIENDO' : 'EN PAUSA';
        this.statusColor = '#1db954';
      } else {
        this.statusText = 'SIN DISPOSITIVO';
        this.statusColor = '#f59e0b';
      }
    }
  },

  dispatchCommand(cmd, extra) {
    var self = this;
    sendCommandToPhone(
      cmd,
      extra,
      function () {},
      function (err) {
        self.statusText = err || 'SIN CONEXIÓN';
        self.statusColor = '#f59e0b';
      }
    );
  },

  setActiveView(viewName) {
    // Soltar foco de corona ANTES de desmontar la vista anterior (evita punteros colgados en C++)
    this.releaseCurrentCrownFocus();

    this.isPlayerView = viewName === 'player';
    this.isVolumeView = viewName === 'volume';
    this.isLyricsView = viewName === 'lyrics';
    this.isMenuView = viewName === 'menu';
    this.isListView = viewName === 'list';
    this.isControlsView = viewName === 'controls';
    this.isSearchView = viewName === 'search';

    if (this.isVolumeView) {
      this.crownPageVal = this.volume;
      this.lastCrownVal = this.volume;
    } else {
      this.crownPageVal = 50;
      this.lastCrownVal = 50;
    }

    this.focusCrownForCurrentView();
    if (this.isPlayerView || this.isLyricsView) {
      this.flashPageDots();
    } else {
      this.showPageDots = false;
    }
  },

  openSearch() {
    this.isNumericKb = false;
    this.kbModeLabel = '123';
    this.setActiveView('search');
  },

  toggleKbMode() {
    this.isNumericKb = !this.isNumericKb;
    this.kbModeLabel = this.isNumericKb ? 'ABC' : '123';
  },

  onKey(ch) {
    if (this.searchQuery.length >= 24) return;
    this.searchQuery = this.searchQuery + ch;
    this.searchDisplay = this.searchQuery;
  },

  onSpace() {
    this.onKey(' ');
  },

  onSymIdx(idx) {
    var syms = ['1','2','3','4','5','6','7','8','9','0','-','/',':','(',')','@','#','+','*','.',',','?','!','_','$','&'];
    if (idx >= 0 && idx < syms.length) {
      this.onKey(syms[idx]);
    }
  },

  onBackspace() {
    if (this.searchQuery.length > 0) {
      this.searchQuery = this.searchQuery.slice(0, this.searchQuery.length - 1);
    }
    this.searchDisplay = this.searchQuery.length > 0 ? this.searchQuery : 'Escribe canción o artista...';
  },

  onClearSearch() {
    this.searchQuery = '';
    this.searchDisplay = 'Escribe canción o artista...';
  },

  onSubmitSearch() {
    var q = this.searchQuery.trim();
    if (!q) return;
    this.listKind = 'track';
    this.listTitle = 'Resultados';
    this.listIconSrc = '/common/ic_search.png';
    this.setActiveView('list');

    if (isPreviewMode()) {
      this.listItems = [
        { n: q + ' (Original)', u: 'demo:s1' },
        { n: q + ' - Live', u: 'demo:s2' },
        { n: q + ' Remix', u: 'demo:s3' }
      ];
      return;
    }

    this.listItems = [{ n: 'Buscando...', u: '' }];
    this.dispatchCommand('SEARCH', { q: q });
  },

  openPlayer() {
    this.setActiveView('player');
  },

  openVolume() {
    this.setActiveView('volume');
  },

  openLyrics() {
    this.setActiveView('lyrics');
    if (!isPreviewMode()) {
      this.dispatchCommand('GET_LYRIC');
    }
  },

  openMenu() {
    this.setActiveView('menu');
  },

  openSectionPlaylists() {
    this.listKind = 'playlist';
    this.listTitle = 'Playlists';
    this.listIconSrc = '/common/ic_playlists.png';
    this.setActiveView('list');
    this.refreshCurrentList();
  },

  openSectionLiked() {
    this.listKind = 'liked';
    this.listTitle = 'Tus Me Gusta';
    this.listIconSrc = '/common/ic_liked.png';
    this.setActiveView('list');
    this.refreshCurrentList();
  },

  openSectionRecent() {
    this.listKind = 'recent';
    this.listTitle = 'Recientes';
    this.listIconSrc = '/common/ic_recent.png';
    this.setActiveView('list');
    this.refreshCurrentList();
  },

  openSectionDevices() {
    this.listKind = 'device';
    this.listTitle = 'Dispositivos';
    this.listIconSrc = '/common/ic_devices.png';
    this.setActiveView('list');
    this.refreshCurrentList();
  },

  openSectionControls() {
    this.setActiveView('controls');
  },

  refreshCurrentList() {
    if (isPreviewMode()) {
      if (this.listKind === 'playlist') {
        this.listItems = [
          { n: 'Entrenamiento', u: 'demo:pl1' },
          { n: 'Chill & Focus', u: 'demo:pl2' },
          { n: 'Rock Clasico', u: 'demo:pl3' },
          { n: 'Viaje Nocturno', u: 'demo:pl4' }
        ];
      } else if (this.listKind === 'liked') {
        this.listItems = [
          { n: 'Weight of Love', u: 'demo:t1' },
          { n: 'Blinding Lights', u: 'demo:t2' },
          { n: 'Midnight City', u: 'demo:t3' }
        ];
      } else if (this.listKind === 'recent') {
        this.listItems = [
          { n: 'Instant Crush', u: 'demo:r1' },
          { n: 'Get Lucky', u: 'demo:r2' },
          { n: 'Do I Wanna Know?', u: 'demo:r3' }
        ];
      } else if (this.listKind === 'device') {
        this.listItems = [
          { n: 'Samsung A56', u: 'demo:d1' },
          { n: 'PC Escritorio', u: 'demo:d2' },
          { n: 'Bocina Sala', u: 'demo:d3' }
        ];
      }
      return;
    }

    this.listItems = [{ n: 'Cargando...', u: '' }];
    if (this.listKind === 'playlist') {
      this.dispatchCommand('GET_PLAYLISTS');
    } else if (this.listKind === 'liked') {
      this.dispatchCommand('GET_LIKED');
    } else if (this.listKind === 'recent') {
      this.dispatchCommand('GET_RECENT');
    } else if (this.listKind === 'device') {
      this.dispatchCommand('GET_DEVICES');
    }
  },

  onSelectListItem(idx) {
    var item = this.listItems[idx];
    if (!item || !item.u) return;

    if (this.listKind === 'playlist') {
      this.track = item.n;
      this.openPlayer();
      this.dispatchCommand('PLAY_PLAYLIST', { uri: item.u });
    } else if (this.listKind === 'liked' || this.listKind === 'recent' || this.listKind === 'track') {
      this.track = item.n;
      this.openPlayer();
      this.dispatchCommand('PLAY_TRACK', { uri: item.u });
    } else if (this.listKind === 'device') {
      this.openPlayer();
      this.dispatchCommand('TRANSFER_DEVICE', { uri: item.u });
    }
  },

  onLike() {
    this.liked = !this.liked;
    this.likeIconSrc = this.liked ? '/common/ic_like_on.png' : '/common/ic_like_off.png';
    this.dispatchCommand('LIKE');
  },

  onPlayPause() {
    this.playing = !this.playing;
    this.playIconSrc = this.playing ? '/common/ic_pause_btn.png' : '/common/ic_play_btn.png';
    this.statusText = this.playing ? 'REPRODUCIENDO' : 'EN PAUSA';
    this.dispatchCommand('PLAY_PAUSE');
  },

  onNext() {
    this.progressSec = 0;
    this.updateProgressLabels();
    this.dispatchCommand('NEXT');
  },

  onPrev() {
    this.progressSec = 0;
    this.updateProgressLabels();
    this.dispatchCommand('PREV');
  },

  onSeekChange(e) {
    if (!e || typeof e.value !== 'number') return;
    this.isSeekingUntil = Date.now() + 600;
    var pct = e.value > 100 ? 100 : (e.value < 0 ? 0 : Math.floor(e.value));
    this.progressPercent = pct;
    if (this.durationSec > 0) {
      this.progressSec = Math.floor((pct * this.durationSec) / 100);
      this.progressText = formatSec(this.progressSec);
      var targetMs = this.progressSec * 1000;
      var self = this;
      if (this.seekDebounceId) clearTimeout(this.seekDebounceId);
      this.seekDebounceId = setTimeout(function () {
        self.dispatchCommand('SEEK', { val: targetMs });
      }, 250);
    }
  },

  onVolTouch(e) {
    try {
      if (!e) return;
      var now = Date.now();
      if (now - this.lastVolTouchMs < 40) return;
      this.lastVolTouchMs = now;

      var pt = (e.touches && e.touches.length)
        ? e.touches[0]
        : ((e.changedTouches && e.changedTouches.length) ? e.changedTouches[0] : e);

      var y = -1;
      if (pt && typeof pt.globalY === 'number') {
        y = pt.globalY - 98;
      } else if (pt && typeof pt.localY === 'number') {
        y = pt.localY;
      } else if (typeof e.globalY === 'number') {
        y = e.globalY - 98;
      } else if (typeof e.localY === 'number') {
        y = e.localY;
      }
      if (y < 0) y = 0;
      if (y > 310) y = 310;

      var pct = Math.round(((310 - y) * 100) / 310);
      this.onSetVol(pct);
    } catch (err) {}
  },

  onSetVol(pct) {
    this.updateVolumeCapsule(pct);
    var targetVal = this.volume;
    var self = this;
    if (this.volDebounceId) clearTimeout(this.volDebounceId);
    this.volDebounceId = setTimeout(function () {
      self.dispatchCommand('VOL_SET', { val: targetVal });
    }, 180);
  },

  onVolSwipe(e) {
    if (!e || !e.direction) return;
    if (e.direction === 'up') {
      this.onSetVol(this.volume + 20);
    } else if (e.direction === 'down') {
      this.onSetVol(this.volume - 20);
    } else if (e.direction === 'right') {
      this.openPlayer();
    }
  },

  onVolumeSliderChange(e) {
    if (!e || typeof e.value !== 'number') return;
    this.updateVolumeCapsule(e.value);
    var targetVal = this.volume;
    var self = this;
    if (this.volDebounceId) clearTimeout(this.volDebounceId);
    this.volDebounceId = setTimeout(function () {
      self.dispatchCommand('VOL_SET', { val: targetVal });
    }, 250);
  },

  onVolUp() {
    this.updateVolumeCapsule(this.volume + 10);
    this.dispatchCommand('VOL_UP');
  },

  onVolDown() {
    this.updateVolumeCapsule(this.volume - 10);
    this.dispatchCommand('VOL_DOWN');
  },

  onShuffle() {
    this.shuffle = !this.shuffle;
    this.applyShuffleRepeatStyles();
    this.dispatchCommand('SHUFFLE');
  },

  onRepeat() {
    if (this.repeatMode === 'off') {
      this.repeatMode = 'context';
    } else if (this.repeatMode === 'context') {
      this.repeatMode = 'track';
    } else {
      this.repeatMode = 'off';
    }
    this.applyShuffleRepeatStyles();
    this.dispatchCommand('REPEAT');
  },

  onSyncNow() {
    this.statusText = 'SINCRONIZANDO...';
    this.dispatchCommand('SYNC');
  },

  onPing() {
    this.statusText = 'ENVIANDO PING...';
    this.dispatchCommand('PING');
  }
};
