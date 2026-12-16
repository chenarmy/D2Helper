// Replace with your deployed HTTPS domain in production (e.g. https://d2.yourdomain.com)
const BASE_URL = 'http://127.0.0.1:3100';

function getUserId() {
  return wx.getStorageSync('d2pulse_uid') || 'wx_local_user';
}

function request(method, path, data) {
  const header = { 'x-user-id': getUserId() };
  if (data !== undefined) {
    header['Content-Type'] = 'application/json';
  }
  return new Promise((resolve, reject) => {
    wx.request({
      url: `${BASE_URL}${path}`,
      method,
      data,
      header,
      timeout: 15000,
      success(res) {
        if (res.statusCode >= 200 && res.statusCode < 300) {
          resolve(res.data);
        } else {
          const msg = (res.data && res.data.error) || `请求失败 (${res.statusCode})`;
          reject(new Error(msg));
        }
      },
      fail(err) {
        reject(new Error(err.errMsg || '网络请求失败，请检查后端服务是否启动'));
      }
    });
  });
}

module.exports = {
  BASE_URL,
  get: (path) => request('GET', path),
  post: (path, data) => request('POST', path, data),
  patch: (path, data) => request('PATCH', path, data),
  del: (path) => request('DELETE', path)
};
