(function () {
  "use strict";
  var app = document.getElementById("app");
  var state = { token: sessionStorage.getItem("ds_token"), user: null, tab: "certs", msg: null, data: {} };

  function el(tag, props, kids) {
    var n = document.createElement(tag);
    props = props || {};
    Object.keys(props).forEach(function (k) {
      if (k === "class") n.className = props[k];
      else if (k.slice(0, 2) === "on") n.addEventListener(k.slice(2), props[k]);
      else if (k === "text") n.textContent = props[k];
      else if (props[k] !== null && props[k] !== undefined) n.setAttribute(k, props[k]);
    });
    (kids || []).forEach(function (c) { if (c) n.appendChild(typeof c === "string" ? document.createTextNode(c) : c); });
    return n;
  }

  function api(method, path, body) {
    var headers = { "Content-Type": "application/json" };
    if (state.token) headers["Authorization"] = "Bearer " + state.token;
    return fetch("/api/v1" + path, { method: method, headers: headers, body: body ? JSON.stringify(body) : undefined })
      .then(function (r) { return r.json().catch(function () { return {}; }).then(function (j) {
        if (r.status === 401 && state.token) { logoutLocal(); }
        if (!r.ok) throw new Error(j.error || ("Request failed (" + r.status + ")"));
        return j; }); });
  }

  function flash(text, kind) { state.msg = { text: text, kind: kind || "ok" }; render(); }
  function logoutLocal() { state.token = null; state.user = null; sessionStorage.removeItem("ds_token"); render(); }

  function fileToBase64(input) {
    return new Promise(function (resolve, reject) {
      var f = input.files && input.files[0];
      if (!f) return resolve(null);
      var r = new FileReader();
      r.onload = function () { resolve(String(r.result).split(",")[1] || ""); };
      r.onerror = function () { reject(new Error("Could not read file")); };
      r.readAsDataURL(f);
    });
  }

  function field(label, input) { return el("div", {}, [el("label", { text: label }), input]); }
  function chip(text, cls) { return el("span", { class: "chip " + (cls || ""), text: text }); }

  // ------------------------------------------------------------------ login
  function loginView() {
    var u = el("input", { autocomplete: "username", autocapitalize: "none" });
    var p = el("input", { type: "password", autocomplete: "current-password" });
    var btn = el("button", { text: "Log in", type: "button" });
    function go() {
      btn.disabled = true;
      api("POST", "/admin/login", { username: u.value, password: p.value }).then(function (r) {
        state.token = r.token; state.user = { username: r.username, role: r.role };
        sessionStorage.setItem("ds_token", r.token); state.msg = null; state.tab = "certs"; loadAll();
      }).catch(function (e) { btn.disabled = false; flash(e.message, "err"); });
    }
    btn.addEventListener("click", go);
    p.addEventListener("keydown", function (e) { if (e.key === "Enter") go(); });
    return el("div", {}, [el("h1", { text: "DroidSign Admin" }), el("p", { class: "muted", text: "Manage the certificates your app users can download." }),
      el("div", { class: "card" }, [field("Username", u), field("Password", p), el("p", {}, [btn])])]);
  }

  // ------------------------------------------------------------------ certificates
  function certCard(c) {
    var details = el("div", { class: "muted" }, [
      (c.team || "No team") + " · " + c.type + " · expires " + (c.expires_at || "unknown") + " · " + c.downloads + " downloads" + (c.has_profile ? " · has profile" : "") + (c.validated ? " · verified" : "")]);
    var actions = el("div", { class: "row" }, []);
    function act(label, cls, fn) { var b = el("button", { class: cls || "ghost", text: label, type: "button" }); b.addEventListener("click", fn); actions.appendChild(b); }
    function setStatus(s) { api("PATCH", "/admin/certificates/" + c.id, { status: s }).then(function () { flash("Status set to " + s + "."); loadAll(); }).catch(function (e) { flash(e.message, "err"); }); }
    if (c.status !== "active") act("Activate", "", function () { setStatus("active"); });
    if (c.status === "active") act("Disable", "ghost", function () { setStatus("disabled"); });
    if (c.status !== "revoked") act("Mark revoked", "ghost", function () { if (confirm("Mark as revoked? Users will stop seeing it.")) setStatus("revoked"); });
    act("Edit", "ghost", function () { state.editing = c.id; render(); });
    act("Delete", "danger", function () { if (confirm("Delete \"" + c.name + "\" and its files permanently?")) api("DELETE", "/admin/certificates/" + c.id).then(function () { flash("Deleted."); loadAll(); }).catch(function (e) { flash(e.message, "err"); }); });
    var kids = [el("div", { class: "row" }, [el("strong", { class: "grow", text: c.name }), chip(c.status, c.status)]), details];
    if (c.notes) kids.push(el("div", { text: c.notes }));
    kids.push(el("div", { class: "muted mono", text: "p12 password: " + (c.p12_password || "(none)") }));
    kids.push(actions);
    return el("div", { class: "card" }, kids);
  }

  function editForm(c) {
    var name = el("input", { value: c.name }), team = el("input", { value: c.team }), exp = el("input", { type: "date", value: c.expires_at || "" });
    var type = el("select", {}, ["development", "distribution", "enterprise", "other"].map(function (t) { var o = el("option", { value: t, text: t }); if (t === c.type) o.selected = true; return o; }));
    var pw = el("input", { value: c.p12_password }), notes = el("textarea", {}); notes.value = c.notes;
    var p12 = el("input", { type: "file" }), prof = el("input", { type: "file" });
    var save = el("button", { text: "Save", type: "button" }), cancel = el("button", { class: "ghost", text: "Cancel", type: "button" });
    cancel.addEventListener("click", function () { state.editing = null; render(); });
    save.addEventListener("click", function () {
      save.disabled = true;
      Promise.all([fileToBase64(p12), fileToBase64(prof)]).then(function (f) {
        var body = { name: name.value, team: team.value, type: type.value, expires_at: exp.value, p12_password: pw.value, notes: notes.value };
        if (f[0]) body.p12_base64 = f[0]; if (f[1]) body.profile_base64 = f[1];
        return api("PATCH", "/admin/certificates/" + c.id, body);
      }).then(function () { state.editing = null; flash("Saved."); loadAll(); }).catch(function (e) { save.disabled = false; flash(e.message, "err"); });
    });
    return el("div", { class: "card" }, [el("h2", { text: "Edit certificate" }), field("Name", name), field("Team", team), field("Type", type), field("Expires", exp),
      field("p12 password", pw), field("Notes", notes), field("Replace .p12 (optional)", p12), field("Replace profile (optional)", prof), el("p", { class: "row" }, [save, cancel])]);
  }

  function certsView() {
    var d = state.data, kids = [];
    if (d.stats) kids.push(el("div", { class: "stats" }, [
      stat(d.stats.certificates.active, "Active"), stat(d.stats.certificates.disabled, "Disabled"), stat(d.stats.certificates.revoked, "Revoked"),
      stat(d.stats.active_but_expired, "Expired"), stat(d.stats.total_downloads, "Downloads")]));
    (d.certs || []).forEach(function (c) { kids.push(state.editing === c.id ? editForm(c) : certCard(c)); });
    if (!(d.certs || []).length) kids.push(el("p", { class: "muted", text: "No certificates yet. Use the Add tab." }));
    return el("div", {}, kids);
  }
  function stat(n, label) { return el("div", { class: "stat" }, [el("b", { text: String(n) }), el("span", { class: "muted", text: label })]); }

  function addView() {
    var name = el("input", { placeholder: "Optional if the .p12 has a name" }), team = el("input"), exp = el("input", { type: "date" });
    var type = el("select", {}, ["development", "distribution", "enterprise", "other"].map(function (t) { return el("option", { value: t, text: t }); }));
    var p12 = el("input", { type: "file" }), pw = el("input", { placeholder: "Password needed to open the .p12" }), prof = el("input", { type: "file" }), notes = el("textarea");
    var go = el("button", { text: "Publish certificate", type: "button" });
    go.addEventListener("click", function () {
      go.disabled = true;
      Promise.all([fileToBase64(p12), fileToBase64(prof)]).then(function (f) {
        if (!f[0]) throw new Error("Choose a .p12 file");
        var body = { name: name.value, team: team.value, type: type.value, expires_at: exp.value, p12_base64: f[0], p12_password: pw.value, notes: notes.value };
        if (f[1]) body.profile_base64 = f[1];
        return api("POST", "/admin/certificates", body);
      }).then(function () { state.tab = "certs"; flash("Certificate published."); loadAll(); }).catch(function (e) { go.disabled = false; flash(e.message, "err"); });
    });
    return el("div", { class: "card" }, [el("h2", { text: "Add a certificate" }),
      el("p", { class: "muted", text: "Only publish certificates you are allowed to share. Anyone using your app will be able to download the .p12 and its password." }),
      field("Name", name), field("Team", team), field("Type", type), field("Expires (auto-filled if the .p12 can be read)", exp),
      field(".p12 file", p12), field(".p12 password", pw), field(".mobileprovision (optional)", prof), field("Notes", notes), el("p", {}, [go])]);
  }

  // ------------------------------------------------------------------ activity / admins / account
  function activityView() {
    var rows = (state.data.audit || []).map(function (a) {
      return el("div", { class: "card" }, [el("div", { class: "row" }, [el("strong", { class: "grow", text: a.action }), el("span", { class: "muted", text: a.ts })]),
        el("div", { class: "muted", text: a.actor + (a.target ? " → " + a.target : "") + (a.detail ? " · " + a.detail : "") + (a.ip ? " · " + a.ip : "") })]);
    });
    return el("div", {}, rows.length ? rows : [el("p", { class: "muted", text: "No activity yet." })]);
  }

  function adminsView() {
    var kids = [], u = el("input", { autocapitalize: "none" }), p = el("input", { type: "password", placeholder: "At least 10 characters" });
    var role = el("select", {}, [el("option", { value: "admin", text: "admin" }), el("option", { value: "owner", text: "owner" })]);
    var add = el("button", { text: "Add admin", type: "button" });
    add.addEventListener("click", function () { api("POST", "/admin/users", { username: u.value, password: p.value, role: role.value }).then(function () { flash("Admin added."); loadAll(); }).catch(function (e) { flash(e.message, "err"); }); });
    (state.data.admins || []).forEach(function (a) {
      var reset = el("button", { class: "ghost", text: "Reset password", type: "button" }), del = el("button", { class: "danger", text: "Remove", type: "button" });
      reset.addEventListener("click", function () { var np = prompt("New password for " + a.username + " (min 10 characters):"); if (np) api("POST", "/admin/users/" + a.id + "/password", { password: np }).then(function () { flash("Password reset."); }).catch(function (e) { flash(e.message, "err"); }); });
      del.addEventListener("click", function () { if (confirm("Remove admin " + a.username + "?")) api("DELETE", "/admin/users/" + a.id).then(function () { flash("Removed."); loadAll(); }).catch(function (e) { flash(e.message, "err"); }); });
      kids.push(el("div", { class: "card" }, [el("div", { class: "row" }, [el("strong", { class: "grow", text: a.username }), chip(a.role)]), el("div", { class: "row" }, [reset, del])]));
    });
    kids.push(el("div", { class: "card" }, [el("h2", { text: "Add admin" }), field("Username", u), field("Password", p), field("Role", role), el("p", {}, [add])]));
    return el("div", {}, kids);
  }

  function accountView() {
    var cur = el("input", { type: "password" }), nw = el("input", { type: "password", placeholder: "At least 10 characters" }), go = el("button", { text: "Change password", type: "button" });
    go.addEventListener("click", function () { api("POST", "/admin/password", { current_password: cur.value, new_password: nw.value }).then(function () { flash("Password changed."); }).catch(function (e) { flash(e.message, "err"); }); });
    return el("div", { class: "card" }, [el("h2", { text: "Change your password" }), field("Current password", cur), field("New password", nw), el("p", {}, [go])]);
  }

  // ------------------------------------------------------------------ shell
  function loadAll() {
    if (!state.token) return render();
    var reqs = [api("GET", "/admin/me"), api("GET", "/admin/certificates"), api("GET", "/admin/stats"), api("GET", "/admin/audit?limit=100")];
    Promise.all(reqs).then(function (r) {
      state.user = r[0]; state.data.certs = r[1].certificates; state.data.stats = r[2]; state.data.audit = r[3].entries;
      if (r[0].role === "owner") return api("GET", "/admin/users").then(function (u) { state.data.admins = u.admins; });
    }).then(render).catch(function (e) { if (state.token) flash(e.message, "err"); });
  }

  function render() {
    app.textContent = "";
    if (state.msg) app.appendChild(el("div", { class: "msg " + state.msg.kind, text: state.msg.text }));
    if (!state.token) { app.appendChild(loginView()); return; }
    var out = el("button", { class: "ghost", text: "Log out", type: "button" });
    out.addEventListener("click", function () { api("POST", "/admin/logout").catch(function () {}).then(logoutLocal); });
    app.appendChild(el("div", { class: "top" }, [el("div", {}, [el("h1", { text: "DroidSign Admin" }), el("span", { class: "muted", text: state.user ? state.user.username + " (" + state.user.role + ")" : "" })]), out]));
    var tabs = [["certs", "Certificates"], ["add", "Add"], ["activity", "Activity"]];
    if (state.user && state.user.role === "owner") tabs.push(["admins", "Admins"]);
    tabs.push(["account", "Account"]);
    app.appendChild(el("div", { class: "tabs" }, tabs.map(function (t) {
      var b = el("button", { class: "tab" + (state.tab === t[0] ? " on" : ""), text: t[1], type: "button" });
      b.addEventListener("click", function () { state.tab = t[0]; state.msg = null; render(); }); return b; })));
    var views = { certs: certsView, add: addView, activity: activityView, admins: adminsView, account: accountView };
    app.appendChild((views[state.tab] || certsView)());
  }

  state.token ? loadAll() : render();
})();
