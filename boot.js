// Carga la lista de emisoras y luego la app. (Se hace así, sin "await" de
// nivel superior, para que funcione también en WebViews de TV algo viejos.)
(function () {
  function start(data) {
    window.RF_DATA = data;
    var s = document.createElement("script");
    s.type = "module";
    s.src = "app.js";
    document.body.appendChild(s);
  }
  fetch("stations.json", { cache: "no-cache" })
    .then(function (r) { return r.json(); })
    .then(start)
    .catch(function () {
      document.getElementById("list").innerHTML =
        '<p class="empty">No se pudo cargar la lista de emisoras.<br>Revisa el internet.</p>';
    });
})();
