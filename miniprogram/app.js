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

  applyNavTheme(theme) {
    const isDark = theme === 'dark';
    wx.setNavigationBarColor({
      frontColor: isDark ? '#ffffff' : '#000000',
      backgroundColor: isDark ? '#232324' : '#ffffff',
      fail: () => {}
    });
    wx.setTabBarStyle({
      color: isDark ? '#86909C' : '#86909C',
      selectedColor: isDark ? '#3C7EFF' : '#165DFF',
      backgroundColor: isDark ? '#232324' : '#FFFFFF',
      borderStyle: isDark ? 'white' : 'black',
      fail: () => {}
    });
  }
});
