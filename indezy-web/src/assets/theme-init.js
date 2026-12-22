(function () {
  try {
    var pref = localStorage.getItem('indezy-theme');
    var dark = pref === 'dark' || ((!pref || pref === 'auto') && window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches);
    if (dark) {
      document.documentElement.classList.add('dark-theme');
      var meta = document.querySelector('meta[name="theme-color"]');
      if (meta) {
        meta.setAttribute('content', '#13121b');
      }
    }
  } catch (e) {
    // Storage unavailable; keep default light theme.
  }
})();
