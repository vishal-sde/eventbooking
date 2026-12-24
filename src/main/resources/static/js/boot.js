// Runs in <head> before anything renders. Kept out of index.html because the
// Content-Security-Policy only allows script files served by this site.
(function () {
    try {
        if (localStorage.getItem("evently_theme") === "dark") {
            document.documentElement.setAttribute("data-theme", "dark");
        }
    } catch (e) { /* storage blocked: keep the light theme */ }
})();
window.GOOGLE_CLIENT_ID = "1089158448681-tj0arp5i78r57cm7dfc6canoekkpvbkp.apps.googleusercontent.com";
