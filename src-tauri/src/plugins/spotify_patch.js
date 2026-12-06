(function () {
  if (window.__spotifyPatchInstalled) return;
  window.__spotifyPatchInstalled = true;

  var OPEN_SPOTIFY = "https://open.spotify.com";

  var postToken = function (type, response) {
    var payload = { type: type, response: response };
    try {
      if (window.__TAURI__ && window.__TAURI__.event) {
        window.__TAURI__.event.emit("spotify-token", payload);
      }
    } catch (e) {}
    try {
      if (window.mobileApp && window.mobileApp.postMessage) {
        window.mobileApp.postMessage(JSON.stringify({ detail: payload }));
      }
    } catch (e) {}
  };

  var emitNav = function (url) {
    try {
      if (window.__TAURI__ && window.__TAURI__.event) {
        window.__TAURI__.event.emit("spotify-nav", { url: url });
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

  var maybeRedirectFromStatus = function () {
    if (
      location.origin === "https://accounts.spotify.com" &&
      location.href.includes("/status")
    ) {
      try {
        if (window.__TAURI__ && window.__TAURI__.window) {
          window.__TAURI__.window.getCurrentWindow().hide();
        }
      } catch (e) {}
      location.replace(OPEN_SPOTIFY);
    }
  };

  maybeRedirectFromStatus();

  var lastUrl = location.href;
  setInterval(function () {
    maybeRedirectFromStatus();
    if (location.href !== lastUrl) {
      lastUrl = location.href;
      emitNav(location.href);
    }
  }, 500);
})();
