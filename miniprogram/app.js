const api = require('./utils/api');

App({
  globalData: {
    userId: '',
    theme: 'light'
  },

  onLaunch() {
    const savedTheme = wx.getStorageSync('d2pulse_theme') || 'light';
    this.globalData.theme = savedTheme;
    this.applyNavTheme(savedTheme);

    const savedUid = wx.getStorageSync('d2pulse_uid');
    if (savedUid) {
      this.globalData.userId = savedUid;
    } else {
      this.wxSilentLogin();
    }
  },

  wxSilentLogin() {
    wx.login({
      success: (res) => {
        api.post('/api/auth/wx-login', { code: res.code || '' })
          .then((data) => {
            const uid = data.userId || 'wx_dev_user';
            this.globalData.userId = uid;
            wx.setStorageSync('d2pulse_uid', uid);
          })
          .catch(() => {
            const fallback = 'wx_local_user';
            this.globalData.userId = fallback;
            wx.setStorageSync('d2pulse_uid', fallback);
          });
      }
    });
  },

  setTheme(theme) {
    this.globalData.theme = theme;
    wx.setStorageSync('d2pulse_theme', theme);
    this.applyNavTheme(theme);
  },

  // 导航栏和标签栏跟随主题：浅色是暖白底 + 金色选中，深色是近黑底 + 亮金色选中
  applyNavTheme(theme) {
    const isDark = theme === 'dark';
    wx.setNavigationBarColor({
      frontColor: isDark ? '#ffffff' : '#000000',
      backgroundColor: isDark ? '#120F0E' : '#F6F4F1',
      fail: () => {}
    });
    wx.setTabBarStyle({
      color: isDark ? '#8C8177' : '#8A8178',
      selectedColor: isDark ? '#E3B85C' : '#8A6A16',
      backgroundColor: isDark ? '#120F0E' : '#F6F4F1',
      borderStyle: isDark ? 'white' : 'black',
      fail: () => {}
    });
  }
});
