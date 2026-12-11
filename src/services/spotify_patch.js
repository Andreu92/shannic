(function () {
  if (window.__spotifyPatchInstalled) return;
  window.__spotifyPatchInstalled = true;

  var postToken = function (type, response) {
    var payload = { type: type, response: response };
    try {
      if (window.__TAURI__ && window.__TAURI__.event) {
        window.__TAURI__.event.emit("browser-message", payload);
      }
    } catch (e) {}
    try {
      if (window.mobileApp && window.mobileApp.postMessage) {
        window.mobileApp.postMessage(JSON.stringify({ detail: payload }));
      }
    } catch (e) {}
  };

  var originalFetch = window.fetch;
  window.fetch = async function (...args) {
    const response = await originalFetch.apply(this, args);
    try {
      const url = args[0].toString();
      if (url.includes("/api/token")) {
        postToken("USER_TOKEN", await response.clone().text());
      }
      if (url.includes("/clienttoken")) {
        postToken("CLIENT_TOKEN", await response.clone().text());
      }
    } catch (e) {}
    return response;
  };
})();
