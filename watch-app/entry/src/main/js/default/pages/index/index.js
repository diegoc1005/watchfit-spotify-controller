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
    clockText: '22:00',
    statusText: 'CONECTANDO',
    statusColor: '#1db954',
    deviceBadge: 'En: Galaxy A56',
    coverSrc: '/common/cover_default.png',
    track: 'WatchFit Spotify',
    artist: 'Abre la app en Android',
    playing: false,
    playIcon: '>',
    liked: false,
    likeColor: '#8b93a5',
    likeBg: '#1a1e28',
    volume: 60,
    volumeLabel: '60%',
    volumePercent: 60,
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
    isLyricsView: false,
    isMenuView: false,
    isListView: false,
    isControlsView: false,
    menuBtnLabel: 'Menú',
    menuBtnBg: '#1a1e28',
    menuBtnColor: '#f8fafc',
    lyricsBtnBg: '#1a1e28',
    lyricsBtnColor: '#f8fafc',

    // Synced lyrics state
    lyricPrev: 'I been tryna call',
    lyricCurr: 'I been on my own for long enough',
    lyricNext: 'Maybe you can show me how to love',

    // Dynamic list state
    listKind: 'playlist',
    listTitle: 'Playlists',
    listIcon: '♪',
    listItems: [
      { n: 'Cargando...', u: '' }
    ]
  },

  timerId: null,
  volDebounceId: null,
  seekDebounceId: null,

  onShow() {
    this.focusCrownForCurrentView();
  },

  focusCrownForCurrentView() {
    var self = this;
    setTimeout(function () {
      try {
        var targetId = self.isPlayerView
          ? 'volumeSlider'
          : (self.isMenuView ? 'menuList' : (self.isListView ? 'dynamicList' : null));
        if (!targetId) return;
        var el = self.$element(targetId);
        if (el && el.rotation) {
          el.rotation({ focus: true });
        }
      } catch (e) {}
    }, 80);
  },

  onSwipe(e) {
    if (!e || e.direction !== 'right') return;
    if (this.isListView || this.isControlsView) {
      this.openMenu();
    } else if (this.isMenuView || this.isLyricsView) {
      this.setActiveView('player');
    } else {
      try {
        app.terminate();
      } catch (err) {}
    }
  },

  onInit() {
    var self = this;
    this.updateClock();
    this.updateProgressLabels();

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
      this.deviceBadge = 'En: Samsung A56';
      this.track = 'Blinding Lights';
      this.artist = 'The Weeknd';
      this.playing = true;
      this.playIcon = '||';
    } else {
      this.dispatchCommand('SYNC');
    }

    this.timerId = setInterval(function () {
      self.updateClock();
      if (self.playing && self.durationSec > 0 && self.progressSec < self.durationSec) {
        self.progressSec = self.progressSec + 1;
        self.updateProgressLabels();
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
      this.deviceBadge = msg.dev ? ('En: ' + msg.dev) : (this.playing ? 'REPRODUCIENDO' : 'SPOTIFY');
      this.playing = Boolean(msg.playing);
      this.playIcon = this.playing ? '||' : '>';
      this.liked = Boolean(msg.liked);
      this.likeColor = this.liked ? '#1db954' : '#8b93a5';
      this.likeBg = this.liked ? '#143622' : '#1a1e28';

      this.volume = typeof msg.volume === 'number' ? msg.volume : -1;
      this.volumeLabel = this.volume >= 0 ? (this.volume + '%') : '--';
      this.volumePercent = this.volume >= 0 ? this.volume : 0;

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
    this.isPlayerView = viewName === 'player';
    this.isLyricsView = viewName === 'lyrics';
    this.isMenuView = viewName === 'menu';
    this.isListView = viewName === 'list';
    this.isControlsView = viewName === 'controls';

    if (this.isLyricsView) {
      this.lyricsBtnBg = '#143622';
      this.lyricsBtnColor = '#1db954';
    } else {
      this.lyricsBtnBg = '#1a1e28';
      this.lyricsBtnColor = '#f8fafc';
    }

    if (this.isMenuView || this.isListView || this.isControlsView) {
      this.menuBtnLabel = 'Player';
      this.menuBtnBg = '#143622';
      this.menuBtnColor = '#1db954';
    } else {
      this.menuBtnLabel = 'Menú';
      this.menuBtnBg = '#1a1e28';
      this.menuBtnColor = '#f8fafc';
    }
    this.focusCrownForCurrentView();
  },

  openPlayer() {
    this.setActiveView('player');
  },

  toggleLyrics() {
    if (this.isLyricsView) {
      this.setActiveView('player');
    } else {
      this.setActiveView('lyrics');
      if (!isPreviewMode()) {
        this.dispatchCommand('GET_LYRIC');
      }
    }
  },

  toggleMenu() {
    if (this.isPlayerView) {
      this.setActiveView('menu');
    } else {
      this.setActiveView('player');
    }
  },

  openMenu() {
    this.setActiveView('menu');
  },

  openSectionPlaylists() {
    this.listKind = 'playlist';
    this.listTitle = 'Playlists';
    this.listIcon = '♪';
    this.setActiveView('list');
    this.refreshCurrentList();
  },

  openSectionLiked() {
    this.listKind = 'liked';
    this.listTitle = 'Tus Me Gusta';
    this.listIcon = '♥';
    this.setActiveView('list');
    this.refreshCurrentList();
  },

  openSectionRecent() {
    this.listKind = 'recent';
    this.listTitle = 'Recientes';
    this.listIcon = 'R';
    this.setActiveView('list');
    this.refreshCurrentList();
  },

  openSectionDevices() {
    this.listKind = 'device';
    this.listTitle = 'Dispositivos';
    this.listIcon = 'D';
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
          { n: 'Blinding Lights', u: 'demo:t1' },
          { n: 'Starboy', u: 'demo:t2' },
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
          { n: '● Samsung A56', u: 'demo:d1' },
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
      this.setActiveView('player');
      this.dispatchCommand('PLAY_PLAYLIST', { uri: item.u });
    } else if (this.listKind === 'liked' || this.listKind === 'recent' || this.listKind === 'track') {
      this.track = item.n;
      this.setActiveView('player');
      this.dispatchCommand('PLAY_TRACK', { uri: item.u });
    } else if (this.listKind === 'device') {
      this.deviceBadge = 'En: ' + item.n.replace('● ', '');
      this.setActiveView('player');
      this.dispatchCommand('TRANSFER_DEVICE', { uri: item.u });
    }
  },

  onLike() {
    this.liked = !this.liked;
    this.likeColor = this.liked ? '#1db954' : '#8b93a5';
    this.likeBg = this.liked ? '#143622' : '#1a1e28';
    this.dispatchCommand('LIKE');
  },

  onPlayPause() {
    this.playing = !this.playing;
    this.playIcon = this.playing ? '||' : '>';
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

  onVolumeSliderChange(e) {
    if (!e || typeof e.value !== 'number') return;
    var val = e.value > 100 ? 100 : (e.value < 0 ? 0 : Math.floor(e.value));
    this.volume = val;
    this.volumePercent = val;
    this.volumeLabel = val + '%';
    var self = this;
    if (this.volDebounceId) clearTimeout(this.volDebounceId);
    this.volDebounceId = setTimeout(function () {
      self.dispatchCommand('VOL_SET', { val: val });
    }, 250);
  },

  onVolUp() {
    if (this.volume >= 0) {
      this.volume = Math.min(100, this.volume + 10);
      this.volumeLabel = this.volume + '%';
      this.volumePercent = this.volume;
    }
    this.dispatchCommand('VOL_UP');
  },

  onVolDown() {
    if (this.volume >= 0) {
      this.volume = Math.max(0, this.volume - 10);
      this.volumeLabel = this.volume + '%';
      this.volumePercent = this.volume;
    }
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
