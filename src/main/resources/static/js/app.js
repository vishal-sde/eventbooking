const state = {
    token: sessionStorage.getItem("evently_token"),
    user: null,
    events: [],
    managedEvents: [],
    bookings: [],
    categories: [],
    editingEventId: null,
    activeCategory: "",
    viewingEventId: null,
    viewingEvent: null,
    wishlist: [],
    wishlistIds: new Set()
};

const $ = (selector, root = document) => root.querySelector(selector);
const $$ = (selector, root = document) => [...root.querySelectorAll(selector)];
// "₹149", "₹1,499", "₹299.50": no ".00" on whole rupees.
const rupees = new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR", minimumFractionDigits: 0, maximumFractionDigits: 0 });
const rupeesPaise = new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR", minimumFractionDigits: 2, maximumFractionDigits: 2 });
const money = { format: value => { const n = Number(value) || 0; return Number.isInteger(n) ? rupees.format(n) : rupeesPaise.format(n); } };
const dateTime = new Intl.DateTimeFormat("en-IN", { dateStyle: "medium", timeStyle: "short" });
const colors = ["#dceca8", "#c8e5df", "#f0d7ad", "#d8d4ef", "#f1cbc5", "#cee1f2"];

// ---- Event cards ------------------------------------------------------------------------------------
const shortDay = new Intl.DateTimeFormat("en-IN", { weekday: "short", day: "numeric", month: "short" });
const shortTime = new Intl.DateTimeFormat("en-IN", { hour: "numeric", minute: "2-digit" });
const coverMonth = new Intl.DateTimeFormat("en-IN", { month: "short" });
const stubWeekday = new Intl.DateTimeFormat("en-IN", { weekday: "short" });
/** "Sat, 26 Dec · 5:30 PM" */
function whenLabel(value) {
    const date = new Date(value);
    return `${shortDay.format(date)} · ${shortTime.format(date).toUpperCase()}`;
}
/** The cheapest way in: the entry fee, plus the cheapest sub-event for a fest. */
function lowestPrice(event) {
    const base = Number(event.ticketPrice || 0);
    const subs = event.subEvents || [];
    return subs.length ? base + Math.min(...subs.map(s => Number(s.price || 0))) : base;
}

/** "Free", "₹299", or for a fest with sub-events "From ₹150" (entry fee + cheapest sub-event). */
function priceLabel(event) {
    const base = Number(event.ticketPrice || 0);
    const subs = event.subEvents || [];
    if (!subs.length) return base === 0 ? "Free" : money.format(base);
    const prices = subs.map(s => base + Number(s.price || 0));
    const low = Math.min(...prices), high = Math.max(...prices);
    if (high === 0) return "Free";
    if (low === high) return money.format(low);
    return low === 0 ? `Free–${money.format(high)}` : `From ${money.format(low)}`;
}
function categoryName(category) {
    const c = category || "OTHER";
    return c.charAt(0) + c.slice(1).toLowerCase();
}

// Events without a poster get a designed cover in their category's colours, never an empty box.
const CATEGORY_TINTS = {
    TECHNOLOGY: ["#4263eb", "#7048e8"], MUSIC: ["#f76707", "#d6336c"], SPORTS: ["#2f9e44", "#0c8599"],
    BUSINESS: ["#1c3d5a", "#1971c2"], ARTS: ["#ae3ec9", "#e64980"], FOOD: ["#f08c00", "#e03131"], OTHER: ["#0b7285", "#2f9e44"]
};
function eventCover(event) {
    if (event.imageUrl) {
        return `<img class="cover-img" src="${escapeHtml(event.imageUrl)}" alt="" loading="lazy" decoding="async">`;
    }
    const [c1, c2] = CATEGORY_TINTS[event.category] || CATEGORY_TINTS.OTHER;
    const date = new Date(event.eventDate);
    return `<div class="cover-art" style="--c1:${c1};--c2:${c2}" aria-hidden="true">
        <span class="cover-date"><b>${date.getDate()}</b>${coverMonth.format(date).toUpperCase()}</span>
        ${event.category && event.category !== "OTHER" ? `<span class="cover-cat">${escapeHtml(categoryName(event.category))}</span>` : ""}
    </div>`;
}

/** One short line under the price: what a visitor most needs to know. */
function availabilityNote(event) {
    if (event.status === "CANCELLED") return { text: "Cancelled", tone: "muted" };
    if (event.status === "COMPLETED" || new Date(event.eventDate) <= new Date()) return { text: "Ended", tone: "muted" };
    if (event.status === "SOLD_OUT" || event.availableSeats <= 0) return { text: "Sold out", tone: "muted" };
    if (!registrationState(event).open) return { text: "Registration closed", tone: "muted" };
    if (event.availableSeats <= 10) return { text: `Only ${event.availableSeats} left`, tone: "hot" };
    if (event.requiresApproval) return { text: "Apply to join", tone: "info" };
    return { text: `${event.availableSeats} spots left`, tone: "" };
}

function eventCard(event) {
    const saved = state.wishlistIds.has(event.id);
    const note = availabilityNote(event);
    // An entry pass: date on the tear-off stub, details on the body, the fest's own poster at the end.
    const date = new Date(event.eventDate);
    return `<article class="event-card pass ${event.imageUrl ? "has-poster" : ""}" data-view="${event.id}" tabindex="0" aria-label="${escapeHtml(event.name)}">
        <div class="pass-stub" aria-hidden="true"><b>${date.getDate()}</b><span>${coverMonth.format(date)}</span><small>${stubWeekday.format(date)}</small></div>
        <div class="event-body">
            <h3>${escapeHtml(event.name)}</h3>
            <p class="event-when">${shortTime.format(date).toUpperCase()}</p>
            <p class="event-where">${escapeHtml(event.venue)}${event.city ? ", " + escapeHtml(event.city) : ""}</p>
            ${event.organizerName ? `<p class="event-host">By ${escapeHtml(event.organizerName)}</p>` : ""}
            <div class="event-foot"><strong>${priceLabel(event)}</strong><span class="event-note ${note.tone}">${note.text}</span></div>
        </div>
        ${event.imageUrl ? `<img class="pass-poster" src="${escapeHtml(event.imageUrl)}" alt="" loading="lazy" decoding="async">` : ""}
        <button class="wishlist-toggle card ${saved ? "active" : ""}" data-wishlist="${event.id}" type="button"
            aria-label="${saved ? "Remove from saved" : "Save event"}" aria-pressed="${saved}">${saved ? "♥" : "♡"}</button>
    </article>`;
}

// Quick filters run on the loaded list; the server handles search, city, category, price and dates.
const quickFilters = new Set();
function matchesQuickFilters(event) {
    const date = new Date(event.eventDate);
    const now = new Date();
    if (quickFilters.has("today") && date.toDateString() !== now.toDateString()) return false;
    if (quickFilters.has("weekend")) {
        const day = now.getDay();                      // 0 Sunday ... 6 Saturday
        const saturday = new Date(now); saturday.setHours(0, 0, 0, 0);
        saturday.setDate(now.getDate() + (day === 0 ? -1 : 6 - day));
        const mondayAfter = new Date(saturday); mondayAfter.setDate(saturday.getDate() + 2);
        if (date < saturday || date >= mondayAfter) return false;
    }
    if (quickFilters.has("free") && lowestPrice(event) !== 0) return false;
    if (quickFilters.has("open") && !registrationState(event).open) return false;
    return true;
}

const statusLabels = { UPCOMING: "Upcoming", SOLD_OUT: "Sold out", CANCELLED: "Cancelled", COMPLETED: "Completed" };
function statusBadge(status) {
    const cls = `status-${status.toLowerCase().replace("_", "-")}`;
    return `<span class="status-badge ${cls}">${statusLabels[status] || status}</span>`;
}

const bookingStatusLabels = {
    PENDING: "Awaiting payment",
    PAYMENT_PENDING: "Payment in progress",
    CONFIRMED: "Confirmed",
    CANCELLED: "Cancelled",
    REFUND_PENDING: "Refund in progress",
    REFUNDED: "Refunded",
    REFUND_FAILED: "Refund failed",
    APPLIED: "Awaiting approval",
    DECLINED: "Not selected"
};

/** Whether new registrations are accepted, and what the main button should say. */
function registrationState(event) {
    const deadlinePassed = event.registrationDeadline && new Date(event.registrationDeadline) <= new Date();
    const open = event.status === "UPCOMING" && event.availableSeats > 0 && new Date(event.eventDate) > new Date()
        && event.registrationOpen !== false && !deadlinePassed;
    const closedLabel = event.status === "UPCOMING" && (deadlinePassed || event.registrationOpen === false) ? "Registration closed" : "Unavailable";
    return { open, label: open ? (event.requiresApproval ? "Apply" : "Book now") : closedLabel };
}

const approvalLabels = { PENDING: "Awaiting review", APPROVED: "Live", REJECTED: "Needs changes" };
function approvalBadge(status) {
    return `<span class="status-badge approval-${String(status).toLowerCase()}">${approvalLabels[status] || status}</span>`;
}

/** One badge per event on the host list: the single state that matters most right now. */
function hostStateBadge(event) {
    const [label, tone] = event.status === "CANCELLED" ? ["Cancelled", "red"]
        : event.approvalStatus === "PENDING" ? ["Awaiting review", "amber"]
        : event.approvalStatus === "REJECTED" ? ["Needs changes", "red"]
        : event.status === "COMPLETED" || new Date(event.eventDate) <= new Date() ? ["Ended", "grey"]
        : event.status === "SOLD_OUT" ? ["Sold out", "amber"]
        : ["Live", "green"];
    return `<span class="state-badge ${tone}">${label}</span>`;
}

function bookingStatusClass(status) {
    if (status === "CANCELLED" || status === "REFUND_FAILED") return "cancelled";
    if (status === "PENDING" || status === "PAYMENT_PENDING" || status === "APPLIED") return "pending";
    if (status === "DECLINED") return "cancelled";
    if (status === "REFUND_PENDING" || status === "REFUNDED") return "refund";
    return "";
}

// Keep in step with com.eventbooking.web.Slugs on the server.
function slugify(name = "") {
    const slug = String(name).normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase()
        .replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 60).replace(/-+$/, "");
    return slug || "event";
}
function eventPath(event) { return `/e/${event.id}-${slugify(event.name)}`; }
function eventUrl(event) { return `${location.origin}${eventPath(event)}`; }
/** An event from the loaded list, or the one open in the details view (it may come from a link). */
function findEvent(id) {
    const numeric = Number(id);
    return state.events.find(e => e.id === numeric)
        || (state.viewingEvent?.id === numeric ? state.viewingEvent : undefined);
}

function escapeHtml(value = "") {
    return String(value).replace(/[&<>'"]/g, char => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "'": "&#39;", '"': "&quot;" })[char]);
}

async function api(path, options = {}) {
    const headers = { ...(options.body ? { "Content-Type": "application/json" } : {}), ...options.headers };
    if (state.token && options.auth !== false) headers.Authorization = `Bearer ${state.token}`;
    const response = await fetch(path, { ...options, headers });
    const body = response.status === 204 ? null : await response.json().catch(() => null);
    if (!response.ok) {
        if (response.status === 401 && options.auth !== false) logout(false);
        const totpNeeded = body?.validationErrors?.totp === "required";
        const validation = body?.validationErrors && !totpNeeded ? Object.values(body.validationErrors).join(". ") : "";
        const error = new Error(validation || body?.message || `Request failed (${response.status})`);
        error.status = response.status;
        error.totpNeeded = totpNeeded;
        throw error;
    }
    return body;
}

function toast(message, type = "success") {
    const item = document.createElement("div");
    item.className = `toast ${type}`;
    if (type === "error") sound.play("error");
    item.textContent = message;
    $("#toastRegion").append(item);
    setTimeout(() => item.remove(), 3500);
}

function setBusy(form, busy) {
    const button = $("button[type='submit']", form);
    if (!button) return;
    if (!button.dataset.label) button.dataset.label = button.textContent;
    button.disabled = busy;
    button.textContent = busy ? "Please wait..." : button.dataset.label;
}

function debounce(fn, delay = 250) {
    let timeoutId;
    return (...args) => {
        clearTimeout(timeoutId);
        timeoutId = setTimeout(() => fn(...args), delay);
    };
}

// ---- Sounds and haptics -----------------------------------------------------------------------
// Tones are synthesised with Web Audio: no files to download, and nothing plays until the user
// has touched the page (browsers require that). Key moments are on by default; tap clicks are off,
// because a phone that clicks on every tap in a meeting gets muted or uninstalled.
const sound = (() => {
    let ctx = null;
    const read = (key, fallback) => {
        try { const v = localStorage.getItem(key); return v === null ? fallback : v === "on"; } catch { return fallback; }
    };
    const settings = { moments: read("evently_sound", true), taps: read("evently_tap_sound", false) };
    function context() {
        const AudioCtx = window.AudioContext || window.webkitAudioContext;
        if (!AudioCtx) return null;
        if (!ctx) ctx = new AudioCtx();
        if (ctx.state === "suspended") ctx.resume();
        return ctx;
    }
    function tone(freq, start, duration, { type = "sine", gain = 0.08 } = {}) {
        const c = context();
        if (!c) return;
        const t = c.currentTime + start;
        const osc = c.createOscillator();
        const amp = c.createGain();
        osc.type = type;
        osc.frequency.setValueAtTime(freq, t);
        amp.gain.setValueAtTime(0.0001, t);
        amp.gain.exponentialRampToValueAtTime(gain, t + 0.012);
        amp.gain.exponentialRampToValueAtTime(0.0001, t + duration);
        osc.connect(amp).connect(c.destination);
        osc.start(t);
        osc.stop(t + duration + 0.03);
    }
    const vibrate = pattern => { try { navigator.vibrate?.(pattern); } catch { /* not supported */ } };
    const cues = {
        tap: () => tone(1800, 0, 0.035, { type: "triangle", gain: 0.03 }),
        success: () => { tone(660, 0, 0.14); tone(990, 0.1, 0.24); vibrate(15); },
        cancel: () => { tone(523, 0, 0.14, { gain: 0.06 }); tone(392, 0.11, 0.26, { gain: 0.06 }); vibrate(25); },
        error: () => { tone(247, 0, 0.11, { type: "triangle", gain: 0.06 }); tone(208, 0.12, 0.16, { type: "triangle", gain: 0.06 }); },
        // Door scanner: two bright beeps to admit, one low buzz to refuse. Distinct in a noisy queue.
        admit: () => { tone(880, 0, 0.09, { gain: 0.14 }); tone(1320, 0.1, 0.16, { gain: 0.14 }); vibrate(30); },
        reject: () => { tone(185, 0, 0.4, { type: "sawtooth", gain: 0.07 }); vibrate([90, 50, 90]); }
    };
    return {
        settings,
        play(name) {
            if (name === "tap" ? !settings.taps : !settings.moments) return;
            try { cues[name]?.(); } catch { /* audio is a nicety, never an error */ }
        },
        set(kind, on) {
            settings[kind] = on;
            try { localStorage.setItem(kind === "taps" ? "evently_tap_sound" : "evently_sound", on ? "on" : "off"); } catch { /* private mode */ }
        }
    };
})();

// ---- City ---------------------------------------------------------------------------------------
// Approximate centres of Indian cities. "Detect my city" compares the phone's position with these
// on the device; the position is never sent to the server.
// Every city the picker offers, from js/cities.js: [name, state, lat, lng].
const INDIA_CITIES = window.INDIA_CITIES || [];
const CITY_TABLE = INDIA_CITIES.map(([name, , lat, lng]) => [name, lat, lng]);
const CITY_STATE = new Map(INDIA_CITIES.map(([name, st]) => [name.toLowerCase(), st]));
const CITY_ALIASES = {
    bangalore: "bengaluru", bombay: "mumbai", madras: "chennai", calcutta: "kolkata", gurgaon: "gurugram",
    "new delhi": "delhi", mysore: "mysuru", mangalore: "mangaluru", trivandrum: "thiruvananthapuram", cochin: "kochi",
    ernakulam: "kochi", vizag: "visakhapatnam", baroda: "vadodara", panaji: "goa", pondicherry: "puducherry",
    trichy: "tiruchirappalli", calicut: "kozhikode", hubli: "hubballi", belgaum: "belagavi"
};
const NEARBY_KM = 60;
const cityPicker = { list: null, loadedAt: 0 };

function cityKey(name = "") {
    const key = name.trim().toLowerCase().replace(/\s+/g, " ");
    return CITY_ALIASES[key] || key;
}

function distanceKm(lat1, lng1, lat2, lng2) {
    const rad = d => d * Math.PI / 180;
    const a = Math.sin(rad(lat2 - lat1) / 2) ** 2
        + Math.cos(rad(lat1)) * Math.cos(rad(lat2)) * Math.sin(rad(lng2 - lng1) / 2) ** 2;
    return 6371 * 2 * Math.asin(Math.sqrt(a));
}

function savedCity() {
    try { return localStorage.getItem("evently_city") || ""; } catch { return ""; }
}

function showCity(name) {
    $("#cityFilter").value = name;
    $("#cityLabel").textContent = name || "All cities";
    $("#cityButton").classList.toggle("is-set", Boolean(name));
    const settingsCity = $("#settingsCity");
    if (settingsCity) settingsCity.textContent = name || "All cities";
}

function initCity() { showCity(savedCity()); }

function chooseCity(name) {
    try { name ? localStorage.setItem("evently_city", name) : localStorage.removeItem("evently_city"); } catch { /* private mode */ }
    showCity(name);
    closeModals();
    loadEvents();
}

async function loadCityList(force = false) {
    if (!force && cityPicker.list && Date.now() - cityPicker.loadedAt < 5 * 60_000) return cityPicker.list;
    cityPicker.list = await api("/api/events/cities", { auth: false });
    cityPicker.loadedAt = Date.now();
    fillCityOptions();
    return cityPicker.list;
}

/** Suggests consistent spellings to organizers, so "Bangalore" and "Bengaluru" don't split a city. */
function fillCityOptions() {
    const names = new Map(CITY_TABLE.map(([name]) => [cityKey(name), name]));
    (cityPicker.list || []).forEach(c => { if (!names.has(cityKey(c.name))) names.set(cityKey(c.name), c.name); });
    $("#cityOptions").innerHTML = [...names.values()].sort().map(n => `<option value="${escapeHtml(n)}">`).join("");
}

/**
 * Every Indian city in the list, not only those with events: cities that have events come
 * first with their count, then the rest A to Z. Search matches the city or the state.
 */
function renderCityList() {
    const raw = $("#citySearch").value.trim().toLowerCase();
    const query = cityKey(raw);
    const current = cityKey($("#cityFilter").value);
    const counts = new Map((cityPicker.list || []).map(c => [cityKey(c.name), c]));
    const all = new Map(CITY_TABLE.map(([name]) => [cityKey(name), name]));
    counts.forEach((c, key) => { if (!all.has(key)) all.set(key, c.name); });   // a city we don't list yet
    const matches = (key, name) => !raw || key.includes(query) || name.toLowerCase().includes(raw)
        || (CITY_STATE.get(name.toLowerCase()) || "").toLowerCase().includes(raw);
    const row = (name, label, meta) => `<button type="button" role="option" class="city-option ${cityKey(name) === current ? "active" : ""}"
        aria-selected="${cityKey(name) === current}" data-city="${escapeHtml(name)}"><span>${escapeHtml(label)}</span><small>${escapeHtml(meta)}</small></button>`;
    const withEvents = [...all].filter(([key, name]) => counts.has(key) && matches(key, name))
        .sort((a, b) => counts.get(b[0]).events - counts.get(a[0]).events || a[1].localeCompare(b[1]));
    const others = [...all].filter(([key, name]) => !counts.has(key) && matches(key, name))
        .sort((a, b) => a[1].localeCompare(b[1]));
    const eventRow = ([key, name]) => {
        const n = counts.get(key).events;
        return row(name, name, `${n} event${n === 1 ? "" : "s"}`);
    };
    const html = [
        raw ? "" : row("", "All cities", "Everything"),
        withEvents.length ? `<p class="city-group">${raw ? "With events" : "Cities with events"}</p>` + withEvents.map(eventRow).join("") : "",
        others.length ? `<p class="city-group">${withEvents.length ? "Other cities" : "Cities"}</p>`
            + others.map(([, name]) => row(name, name, CITY_STATE.get(name.toLowerCase()) || "")).join("") : ""
    ].join("");
    $("#cityList").innerHTML = withEvents.length || others.length || !raw ? html
        : `<p class="empty-hint">No city called "${escapeHtml($("#citySearch").value.trim())}" in our list yet.</p>`;
}

async function openCityPicker() {
    $("#citySearch").value = "";
    $("#cityList").innerHTML = `<p class="empty-hint">Loading cities...</p>`;
    openModal("cityModal");
    try { await loadCityList(); renderCityList(); }
    catch (error) { $("#cityList").innerHTML = `<p class="empty-hint">${escapeHtml(error.message)}</p>`; }
}

function detectCity() {
    const button = $("#detectCity");
    if (!navigator.geolocation || !window.isSecureContext) {
        toast("Location isn't available here. Pick your city from the list.", "error");
        return;
    }
    button.disabled = true;
    button.lastChild.textContent = "Finding you...";
    const done = () => { button.disabled = false; button.lastChild.textContent = "Detect my city"; };
    navigator.geolocation.getCurrentPosition(async position => {
        const { latitude, longitude } = position.coords;
        try {
            const cities = await loadCityList();
            const coords = new Map(CITY_TABLE.map(([name, lat, lng]) => [cityKey(name), [lat, lng]]));
            let best = null;
            for (const city of cities) {
                const at = coords.get(cityKey(city.name));
                if (!at) continue;
                const km = distanceKm(latitude, longitude, at[0], at[1]);
                if (km <= NEARBY_KM && (!best || km < best.km)) best = { name: city.name, km };
            }
            const [near] = CITY_TABLE.map(([name, lat, lng]) => [name, distanceKm(latitude, longitude, lat, lng)])
                .sort((a, b) => a[1] - b[1]);
            if (best) {
                sound.play("success");
                toast(`Showing events in ${best.name}`);
                chooseCity(best.name);
            } else if (near && near[1] <= NEARBY_KM) {
                // Your city, even before it has events: the empty list says so and stays filtered.
                toast(`You're in ${near[0]}. No events there yet.`);
                chooseCity(near[0]);
            } else {
                toast("We couldn't match your location to a city. Pick one from the list.", "error");
            }
        } catch (error) { toast(error.message, "error"); }
        finally { done(); }
    }, error => {
        done();
        toast(error.code === error.PERMISSION_DENIED
            ? "Location permission is off. Pick your city from the list instead."
            : "Couldn't find your location. Pick your city from the list.", "error");
    }, { enableHighAccuracy: false, timeout: 10_000, maximumAge: 10 * 60_000 });
}

// ---- Screens (router) ----------------------------------------------------------------------------
if ("scrollRestoration" in history) history.scrollRestoration = "manual";
window.addEventListener("load", () => {
    if (document.body.dataset.screen && document.body.dataset.screen !== "home") window.scrollTo({ top: 0, behavior: "instant" });
});

const ROUTES = {
    home: {},
    events: { view: "home", anchor: "events" },
    dashboard: { auth: true },
    wishlist: { auth: true },
    admin: { auth: true, host: true },
    profile: { auth: true },
    account: { auth: true, tab: "profile" },
    settings: { auth: true, tab: "profile" },
    earnings: { auth: true, host: true, tab: "profile", load: () => loadEarnings() },
    settlements: { auth: true, adminOnly: true, tab: "profile", load: () => loadSettlements() }
};
let lastView = null;

function route({ navigated = false } = {}) {
    let name = location.hash.slice(1) || "home";
    if (!ROUTES[name]) name = "home";
    const config = ROUTES[name];
    const canHost = ["ADMIN", "ORGANIZER"].includes(state.user?.role);
    if (config.auth && !state.user) {
        if (state.token) return;                 // session still loading; route() runs again after it
        history.replaceState(null, "", location.pathname + "#home");
        name = "home";
        if (navigated) openModal("loginModal");
    } else if ((config.host && !canHost) || (config.adminOnly && state.user?.role !== "ADMIN")) {
        history.replaceState(null, "", location.pathname + "#profile");
        name = "profile";
    }
    const view = ROUTES[name].view || name;
    $$("[data-route]").forEach(section => section.classList.toggle("route-off", section.dataset.route !== view));
    document.body.dataset.screen = view;
    const tab = ROUTES[name].tab || view;
    $$("#tabbar [data-tab]").forEach(a => a.classList.toggle("active", a.dataset.tab === tab));
    $$(".main-nav [data-nav]").forEach(a => a.classList.toggle("active", a.dataset.nav === tab));
    if (ROUTES[name].anchor) {
        requestAnimationFrame(() => document.getElementById(ROUTES[name].anchor)?.scrollIntoView({ behavior: navigated ? "smooth" : "auto" }));
    } else if (view !== lastView) {
        // Each screen opens at its top. The browser also tries to jump to the element whose id
        // matches the #hash while the page loads, so repeat once it has settled.
        window.scrollTo({ top: 0, behavior: "instant" });
        requestAnimationFrame(() => window.scrollTo({ top: 0, behavior: "instant" }));
    }
    if (view !== lastView && ROUTES[name].load) ROUTES[name].load();
    lastView = view;
}


// ---- Bookings: upcoming vs past -----------------------------------------------------------------
const FINISHED_STATUSES = new Set(["CANCELLED", "EXPIRED", "DECLINED", "REFUNDED", "REFUND_PENDING", "REFUND_FAILED"]);
const IN_PROGRESS_GRACE_MS = 6 * 3600_000; // an event that started an hour ago still needs its ticket

function isUpcomingBooking(booking) {
    if (FINISHED_STATUSES.has(booking.status)) return false;
    if (!booking.eventDate) return true;
    return new Date(booking.eventDate).getTime() + IN_PROGRESS_GRACE_MS > Date.now();
}

function resetPasswordToggles(root = document) {
    $$("[data-password-toggle]", root).forEach(button => {
        const input = button.closest(".password-control")?.querySelector("input");
        if (!input) return;
        input.type = "password";
        button.setAttribute("aria-label", "Show password");
        button.setAttribute("aria-pressed", "false");
        button.title = "Show password";
    });
}

function setupPasswordToggles() {
    document.addEventListener("click", event => {
        const button = event.target.closest("[data-password-toggle]");
        if (!button) return;
        const input = button.closest(".password-control")?.querySelector("input");
        if (!input) return;
        const showPassword = input.type === "password";
        input.type = showPassword ? "text" : "password";
        const label = showPassword ? "Hide password" : "Show password";
        button.setAttribute("aria-label", label);
        button.setAttribute("aria-pressed", String(showPassword));
        button.title = label;
        input.focus({ preventScroll: true });
    });
}

const MODAL_CLOSE_MS = 180;

function openModal(id) {
    const modal = document.getElementById(id);
    if (!modal) return;
    clearTimeout(modal.closeTimer);
    modal.classList.remove("closing");
    modal.classList.add("open");
    modal.setAttribute("aria-hidden", "false");
    // Typing-first windows (sign in, codes) focus their first box. Phones would pop the keyboard or
    // a date picker over everything else, so touch screens skip it.
    if (!matchMedia("(pointer: coarse)").matches && !modal.hasAttribute("data-no-autofocus")) {
        $("input:not([type='hidden'])", modal)?.focus();
    }
}

function closeModals() {
    const instant = matchMedia("(prefers-reduced-motion: reduce)").matches;
    $$(".modal.open:not(.closing)").forEach(modal => {
        modal.setAttribute("aria-hidden", "true");
        if (instant) { modal.classList.remove("open"); return; }
        // Play the exit animation, then hide. openModal() cancels this if the window is reopened.
        modal.classList.add("closing");
        modal.closeTimer = setTimeout(() => modal.classList.remove("open", "closing"), MODAL_CLOSE_MS);
    });
    resetPasswordToggles();
    closeSharePopover();
    stopScanner();
    if (location.pathname.startsWith("/e/")) history.replaceState(null, "", "/" + location.hash);
}

function updateSessionUi() {
    const loggedIn = Boolean(state.user);
    $("#guestActions").classList.toggle("hidden", loggedIn);
    $("#profileMenu").classList.toggle("hidden", !loggedIn);
    $("#dashboardLink").classList.toggle("hidden", !loggedIn);
    $("#dashboard").classList.toggle("hidden", !loggedIn);
    $("#profileLink").classList.toggle("hidden", !loggedIn);
    $("#profile").classList.toggle("hidden", !loggedIn);
    $("#account").classList.toggle("hidden", !loggedIn);
    $("#settings").classList.toggle("hidden", !loggedIn);
    $("#wishlistLink").classList.toggle("hidden", !loggedIn);
    $("#wishlist").classList.toggle("hidden", !loggedIn);
    $("#earnings").classList.toggle("hidden", !loggedIn);
    $("#settlements").classList.toggle("hidden", !loggedIn);
    if (loggedIn) {
        $("#profileEmailField").value = state.user.email;
        $("#profileForm").elements.name.value = state.user.name;
        $("#profileForm").elements.phone.value = state.user.phone || "";
        $("#profileForm").elements.hostName.value = state.user.hostName || "";
        $("#hostNameField").classList.toggle("hidden", !["ADMIN", "ORGANIZER"].includes(state.user.role));
    }
    const heroBtn = document.getElementById("heroRegisterBtn");
    if (heroBtn) heroBtn.classList.toggle("hidden", loggedIn);
    const admin = state.user?.role === "ADMIN";
    const organizer = state.user?.role === "ORGANIZER";
    const canManage = admin || organizer;
    $("#adminLink").classList.toggle("hidden", !canManage);
    $("#adminLink").textContent = admin ? "Admin" : "Host";
    $("#tabbar").classList.toggle("hidden", !loggedIn);
    document.body.classList.toggle("has-tabbar", loggedIn);
    $("#tabHost").classList.toggle("hidden", !canManage);
    $("#tabHostLabel").textContent = admin ? "Admin" : "Host";
    $("#admin").classList.toggle("hidden", !canManage);
    $("#adminStats").classList.toggle("hidden", !admin);
    $("#seatsPanel").classList.toggle("hidden", !admin);
    $("#reviewPanel").classList.toggle("hidden", !admin);
    $("#adminEyebrow").textContent = admin ? "Control room" : "Organizer";
    $("#adminHeading").textContent = admin ? "Event management" : "Your events";
    $("#adminEventsHeading").textContent = admin ? "All events" : "My events";
    $("#eventSubmit").dataset.label = state.editingEventId ? "Save changes" : (admin ? "Publish event" : "Submit for review");
    if (!state.editingEventId) $("#eventSubmit").textContent = $("#eventSubmit").dataset.label;
    $("#organizerCta").classList.toggle("hidden", state.user?.role !== "USER");
    $("#hostMenuLink").classList.toggle("hidden", !canManage);
    $("#earningsMenuLink").classList.toggle("hidden", state.user?.role !== "ORGANIZER");
    $("#settlementsMenuLink").classList.toggle("hidden", !admin);
    if (loggedIn) {
        const roleNames = { USER: "Member", ORGANIZER: "Organizer", ADMIN: "Admin" };
        $("#accountName").textContent = state.user.name;
        $("#accountEmail").textContent = state.user.email;
        $("#accountRole").textContent = roleNames[state.user.role] || state.user.role;
        $("#accountAvatar").textContent = state.user.name.charAt(0).toUpperCase();
        $("#deleteAccountBtn").classList.toggle("hidden", state.user.role === "ADMIN");
        $("#profileName").textContent = state.user.name;
        $("#profileRole").textContent = roleNames[state.user.role] || state.user.role;
        $("#avatarButton").textContent = state.user.name.charAt(0).toUpperCase();
    }
    route();
}

async function restoreSession() {
    if (!state.token) return updateSessionUi();
    try {
        state.user = await api("/api/auth/me");
        updateSessionUi();
        await Promise.all([loadBookings(), loadWishlist()]);
    } catch {
        logout(false);
    }
}

function logout(showToast = true) {
    sessionStorage.removeItem("evently_token");
    clearCachedTickets();
    state.token = null;
    state.user = null;
    state.bookings = [];
    state.managedEvents = [];
    state.wishlist = [];
    state.wishlistIds = new Set();
    updateSessionUi();
    renderBookings();
    renderWishlist();
    renderEvents();
    if (showToast) toast("You have been logged out");
}

async function login(email, password, totp) {
    const result = await api("/api/auth/login", {
        method: "POST", auth: false, body: JSON.stringify({ email, password, totp: totp || null })
    });
    applySession(result);
}

function applySession(result) {
    state.token = result.token;
    state.user = result.user;
    sessionStorage.setItem("evently_token", result.token);
    updateSessionUi();
    closeModals();
    Promise.all([loadBookings(), loadWishlist(), loadManagedEvents()]);
    sound.play("success");
    toast(`Welcome, ${state.user.name}`);
}

async function loadWishlist() {
    if (!state.user) return;
    try {
        state.wishlist = await api("/api/wishlist");
        state.wishlistIds = new Set(state.wishlist.map(item => item.event.id));
        renderWishlist();
        renderEvents();
    } catch (error) {
        toast(error.message, "error");
    }
}

function renderWishlist() {
    const grid = $("#wishlistGrid");
    if (!grid) return;
    $("#wishlistEmpty").classList.toggle("hidden", state.wishlist.length > 0);
    grid.innerHTML = state.wishlist.map(item => eventCard(item.event)).join("");
}

async function toggleWishlist(eventId) {
    if (!state.user) {
        toast("Log in to save events to your wishlist", "error");
        return openModal("loginModal");
    }
    const id = Number(eventId);
    try {
        if (state.wishlistIds.has(id)) {
            await api(`/api/wishlist/${id}`, { method: "DELETE" });
            state.wishlistIds.delete(id);
            state.wishlist = state.wishlist.filter(item => item.event.id !== id);
            toast("Removed from wishlist");
        } else {
            const saved = await api(`/api/wishlist/${id}`, { method: "POST" });
            state.wishlistIds.add(id);
            state.wishlist.unshift(saved);
            toast("Saved to wishlist");
        }
        renderWishlist();
        renderEvents();
        if (state.viewingEventId === id) updateWishlistButton(id);
    } catch (error) {
        toast(error.message, "error");
    }
}

function updateWishlistButton(eventId) {
    const btn = $("#detailsWishlistButton");
    if (!btn) return;
    const saved = state.wishlistIds.has(Number(eventId));
    btn.textContent = saved ? "♥" : "♡";
    btn.classList.toggle("active", saved);
    btn.setAttribute("aria-pressed", String(saved));
}

async function loadCategories() {
    try {
        state.categories = await api("/api/events/categories", { auth: false });
        // No "All" chip: no category picked means all; tapping the picked one again clears it.
        $("#categoryChips").innerHTML = state.categories.map(category => `<button type="button" class="chip ${state.activeCategory === category ? "active" : ""}" data-category="${category}" aria-pressed="${state.activeCategory === category}">${escapeHtml(category.charAt(0) + category.slice(1).toLowerCase())}</button>`).join("");
        const select = $("#eventFormCategory");
        // "Other" is the default: an organizer who skips this field shouldn't be filed under Music.
        if (select) select.innerHTML = state.categories.map(category => `<option value="${category}" ${category === "OTHER" ? "selected" : ""}>${escapeHtml(category.charAt(0) + category.slice(1).toLowerCase())}</option>`).join("");
    } catch (error) {
        toast(error.message, "error");
    }
}

function showEventSkeletons() {
    $("#eventsEmpty").classList.add("hidden");
    $("#eventGrid").innerHTML = Array.from({ length: 6 }).map(() => `
        <div class="skeleton-card">
            <div class="skeleton-block visual"></div>
            <div class="skeleton-body">
                <div class="skeleton-block line"></div>
                <div class="skeleton-block line short"></div>
                <div class="skeleton-block line"></div>
            </div>
        </div>`).join("");
}

async function loadEvents() {
    showEventSkeletons();
    try {
        const params = new URLSearchParams();
        const term = $("#eventSearch").value.trim();
        const minSeats = $("#availabilityFilter").value;
        const city = $("#cityFilter").value.trim();
        const dateFrom = $("#dateFilter").value;
        const minPrice = $("#minPriceFilter").value;
        const maxPrice = $("#maxPriceFilter").value;
        if (term) params.set("search", term);
        if (minSeats > 0) params.set("minSeats", minSeats);
        if (state.activeCategory) params.set("category", state.activeCategory);
        if (city) params.set("city", city);
        if (dateFrom) params.set("dateFrom", `${dateFrom}T00:00:00`);
        if (minPrice) params.set("minPrice", minPrice);
        if (maxPrice) params.set("maxPrice", maxPrice);
        params.set("size", "50"); // load up to 50 events

        const result = await api(`/api/events?${params}`, { auth: false });
        state.events = result.content; // ← extract content from PagedResponse
        state.events.sort((a, b) => new Date(a.eventDate) - new Date(b.eventDate));
        renderEvents();
        renderSpotlight();
        loadManagedEvents();
    } catch (error) {
        toast(error.message, "error");
        $("#eventGrid").innerHTML = "";
        $("#eventsEmpty").classList.remove("hidden");
    }
}

function filteredEvents() {
    return state.events.filter(matchesQuickFilters);
}

function clearAllFilters() {
    $("#eventSearch").value = "";
    try { localStorage.removeItem("evently_city"); } catch { /* private mode */ }
    showCity("");
    $("#dateFilter").value = "";
    $("#minPriceFilter").value = "";
    $("#maxPriceFilter").value = "";
    $("#availabilityFilter").value = "0";
    quickFilters.clear();
    $$("#quickChips [data-quick]").forEach(c => { c.classList.remove("active"); c.setAttribute("aria-pressed", "false"); });
    updateFilterCount();
    state.activeCategory = "";
    loadCategories();
    loadEvents();
}

function renderEvents() {
    const events = filteredEvents();
    $("#eventsEmpty").classList.toggle("hidden", events.length > 0);
    const city = $("#cityFilter").value;
    $("#eventsEmpty strong").textContent = city ? `Nothing coming up in ${city} yet` : "No events found";
    $("#eventsEmpty span").textContent = city
        ? "Try another city, or clear your filters to see everything."
        : "Try changing your search or filters, or check back soon for new experiences.";
    if (state.events.length && !state.gridSettled) {
        state.gridSettled = true;
        setTimeout(() => $("#eventGrid").classList.add("settled"), 900);
    }
    const heading = [quickFilters.has("today") ? "Today" : quickFilters.has("weekend") ? "This weekend" : "Upcoming",
        state.activeCategory ? categoryName(state.activeCategory).toLowerCase() : "", "events"].filter(Boolean).join(" ");
    $("#eventsHeading").textContent = heading.charAt(0).toUpperCase() + heading.slice(1);
    $("#eventsCount").textContent = events.length ? `${events.length} ${events.length === 1 ? "event" : "events"}` : "";
    $("#eventGrid").innerHTML = events.map(eventCard).join("");
}

function pad(n) { return String(n).padStart(2, "0"); }
function toIcsUtc(date) {
    return `${date.getUTCFullYear()}${pad(date.getUTCMonth() + 1)}${pad(date.getUTCDate())}T${pad(date.getUTCHours())}${pad(date.getUTCMinutes())}${pad(date.getUTCSeconds())}Z`;
}

function buildCalendarLinks(event) {
    const start = new Date(event.eventDate);
    const end = new Date(start.getTime() + 2 * 60 * 60 * 1000); // assume 2hr duration
    const title = encodeURIComponent(event.name);
    const location = encodeURIComponent([event.venue, event.city].filter(Boolean).join(", "));
    const details = encodeURIComponent(event.description || "Booked via Evently");
    const google = `https://calendar.google.com/calendar/render?action=TEMPLATE&text=${title}&dates=${toIcsUtc(start)}/${toIcsUtc(end)}&details=${details}&location=${location}`;
    const outlook = `https://outlook.live.com/calendar/0/deeplink/compose?path=/calendar/action/compose&rru=addevent&subject=${title}&startdt=${start.toISOString()}&enddt=${end.toISOString()}&body=${details}&location=${location}`;
    const ics = [
        "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Evently//EN", "BEGIN:VEVENT",
        `UID:${Date.now()}@evently`, `DTSTAMP:${toIcsUtc(new Date())}`,
        `DTSTART:${toIcsUtc(start)}`, `DTEND:${toIcsUtc(end)}`,
        `SUMMARY:${event.name}`, `LOCATION:${[event.venue, event.city].filter(Boolean).join(", ")}`,
        `DESCRIPTION:${(event.description || "Booked via Evently").replace(/\n/g, " ")}`,
        "END:VEVENT", "END:VCALENDAR"
    ].join("\r\n");
    return { google, outlook, ics };
}

const TICKET_CACHE_PREFIX = "evently_ticket_";

/** The QR shows a server-signed token, cached so the ticket still opens with no signal at the venue. */
async function renderTicketQr(booking) {
    const box = $("#ticketQr");
    const note = $("#ticketNote");
    const cacheKey = TICKET_CACHE_PREFIX + booking.bookingRef;
    let token = null;
    try { token = localStorage.getItem(cacheKey); } catch { /* storage blocked */ }
    if (!token) box.innerHTML = `<p class="empty-hint">Loading ticket...</p>`;
    try {
        const ticket = await api(`/api/bookings/${encodeURIComponent(booking.bookingRef)}/ticket`);
        token = ticket.token;
        try { localStorage.setItem(cacheKey, token); } catch { /* storage blocked */ }
    } catch (error) {
        if (!token) {
            box.innerHTML = `<p class="empty-hint">Could not load your ticket. Check your connection and try again.</p>`;
            return;
        }
    }
    const qr = qrcode(0, "M");
    qr.addData(token);
    qr.make();
    box.innerHTML = qr.createSvgTag({ cellSize: 5, margin: 2 });
    note.textContent = booking.checkedInAt
        ? `Checked in at ${dateTime.format(new Date(booking.checkedInAt))}.`
        : "Show this QR code at the entrance. It works offline once it has loaded.";
}

function clearCachedTickets() {
    try {
        Object.keys(localStorage).filter(k => k.startsWith(TICKET_CACHE_PREFIX)).forEach(k => localStorage.removeItem(k));
    } catch { /* storage blocked */ }
}

function openTicket(bookingRef) {
    const booking = state.bookings.find(b => b.bookingRef === bookingRef);
    if (!booking) return;
    const event = findEvent(booking.eventId) || {};
    $("#ticketEventName").textContent = booking.eventName;
    $("#ticketRef").textContent = booking.bookingRef;
    $("#ticketUser").textContent = booking.userName || state.user?.name || "";
    $("#ticketVenue").textContent = [event.venue, event.city].filter(Boolean).join(", ") || "—";
    $("#ticketDate").textContent = event.eventDate ? dateTime.format(new Date(event.eventDate)) : "—";
    $("#ticketSeats").textContent = booking.seatsBooked;
    $("#ticketSubEventsRow").classList.toggle("hidden", !booking.subEvents);
    $("#ticketSubEvents").textContent = booking.subEvents || "";

    renderTicketQr(booking);
    if (event.eventDate) {
        const links = buildCalendarLinks(event);
        $("#ticketCalGoogle").href = links.google;
        $("#ticketCalOutlook").href = links.outlook;
        $("#ticketCalIcs").onclick = () => {
            const blob = new Blob([links.ics], { type: "text/calendar" });
            const url = URL.createObjectURL(blob);
            const a = document.createElement("a");
            a.href = url;
            a.download = `${booking.bookingRef}.ics`;
            a.click();
            URL.revokeObjectURL(url);
        };
    }
    openModal("ticketModal");
}

let shareEventContext = null;
function openSharePopover(anchor, event) {
    shareEventContext = event;
    const popover = $("#sharePopover");
    popover.classList.remove("hidden");
    const rect = anchor.getBoundingClientRect();
    popover.style.top = `${window.scrollY + rect.bottom + 8}px`;
    const width = popover.offsetWidth || 220;
    popover.style.left = `${window.scrollX + Math.max(12, Math.min(rect.left, window.innerWidth - width - 12))}px`;
}
function closeSharePopover() {
    $("#sharePopover").classList.add("hidden");
    shareEventContext = null;
}

async function openEventDetails(eventId, { fromLink = false } = {}) {
    let event = state.events.find(item => item.id === Number(eventId));
    if (!event) {
        try {
            event = await api(`/api/events/${Number(eventId)}`);
        } catch {
            if (fromLink) {
                toast("This event is not available", "error");
                history.replaceState(null, "", "/");
            }
            return;
        }
    }
    state.viewingEventId = event.id;
    state.viewingEvent = event;
    if (location.pathname !== eventPath(event)) history.replaceState(null, "", eventPath(event));
    const date = new Date(event.eventDate);
    const { open: bookable, label: bookLabel } = registrationState(event);
    const note = availabilityNote(event);
    $("#detailsImage").innerHTML = eventCover(event);
    $("#detailsBadges").innerHTML = ["CANCELLED", "COMPLETED"].includes(event.status) ? statusBadge(event.status) : "";
    // "Other" tells a visitor nothing, so it isn't shown.
    $("#detailsCategory").textContent = event.category && event.category !== "OTHER" ? categoryName(event.category) : "";
    $("#detailsName").textContent = event.name;
    $("#detailsHostRow").classList.toggle("hidden", !event.organizerName);
    $("#detailsHost").textContent = event.organizerName || "";
    $("#detailsHostInitial").textContent = (event.organizerName || "E").charAt(0).toUpperCase();
    $("#detailsDate").textContent = new Intl.DateTimeFormat("en-IN", { weekday: "long", day: "numeric", month: "long", year: "numeric" }).format(date);
    $("#detailsTime").textContent = shortTime.format(date).toUpperCase();
    $("#detailsVenue").textContent = event.venue;
    $("#detailsMeta").textContent = event.city || "Venue";
    $("#detailsMapLink").href = `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent([event.venue, event.city].filter(Boolean).join(", "))}`;
    $("#detailsSeats").textContent = note.text;
    $("#detailsSeatsNote").textContent = `${event.totalSeats} spots in total`;
    $("#detailsDescription").textContent = event.description || "The organizer hasn't added a description yet.";
    const subs = event.subEvents || [];
    $("#detailsSubEvents").classList.toggle("hidden", !subs.length);
    $("#detailsSubEventList").innerHTML = subs.map(s => {
        const full = s.availableSeats <= 0;
        const price = Number(event.ticketPrice || 0) + Number(s.price || 0);
        return `<div class="sub-event-line ${full ? "is-full" : ""}">
            <div><strong>${escapeHtml(s.name)}</strong>${s.startsAt ? `<small>${dateTime.format(new Date(s.startsAt))}</small>` : ""}${s.description ? `<small>${escapeHtml(s.description)}</small>` : ""}</div>
            <div class="sub-event-side"><b>${price === 0 ? "Free" : money.format(price)}</b><small class="${!full && s.availableSeats <= 10 ? "hot" : ""}">${full ? "Full" : s.availableSeats <= 10 ? `${s.availableSeats} left` : `${s.availableSeats} seats`}</small></div>
        </div>`;
    }).join("");
    $("#detailsPrice").textContent = priceLabel(event);
    $("#detailsPriceNote").textContent = event.requiresApproval ? "Organizer approves each registration"
        : (event.subEvents || []).length ? (priceLabel(event) === "Free" ? "No payment needed"
            : Number(event.ticketPrice) > 0 ? `${money.format(event.ticketPrice)} entry, plus what you pick`
            : "Pay only for what you pick")
        : Number(event.ticketPrice) === 0 ? "No payment needed" : "per ticket";
    $("#detailsPolicy").textContent = event.cancellationPolicy || "";
    const bookBtn = $("#detailsBookButton");
    bookBtn.disabled = !bookable;
    bookBtn.textContent = bookable ? bookLabel : note.text;
    const notes = [];
    if (event.requiresApproval) notes.push("The organizer reviews every registration. If you're approved, your ticket arrives by email.");
    if (event.registrationDeadline) notes.push(`Registrations ${new Date(event.registrationDeadline) > new Date() ? "close" : "closed"} ${dateTime.format(new Date(event.registrationDeadline))}.`);
    $("#detailsRegistration").textContent = notes.join(" ");
    $("#detailsRegistration").classList.toggle("hidden", notes.length === 0);
    updateWishlistButton(event.id);
    loadReviews(event.id);
    openModal("eventDetailsModal");
}

async function loadReviews(eventId) {
    const list = $("#reviewsList");
    list.innerHTML = `<p class="empty-hint">Loading reviews…</p>`;
    try {
        const summary = await api(`/api/events/${eventId}/reviews`, { auth: false });
        $("#reviewsSummary").textContent = summary.totalReviews
            ? `★ ${summary.averageRating.toFixed(1)} · ${summary.totalReviews} review${summary.totalReviews === 1 ? "" : "s"}`
            : "No reviews yet";
        list.innerHTML = summary.reviews.length
            ? summary.reviews.map(r => `<div class="review-item">
                <div class="review-item-head"><strong>${escapeHtml(r.userName)}</strong><span>${"★".repeat(r.rating)}${"☆".repeat(5 - r.rating)}</span></div>
                ${r.comment ? `<p>${escapeHtml(r.comment)}</p>` : ""}
                <small>${dateTime.format(new Date(r.createdAt))}</small>
            </div>`).join("")
            : `<p class="empty-hint">Be the first to review this event.</p>`;

        const event = findEvent(eventId);
        const hasConfirmedBooking = state.bookings.some(b => b.eventId === eventId && b.status === "CONFIRMED");
        const alreadyReviewed = summary.reviews.some(r => r.userId === state.user?.id);
        const eligible = state.user && event?.status === "COMPLETED" && hasConfirmedBooking && !alreadyReviewed;
        $("#reviewForm").classList.toggle("hidden", !eligible);
        $("#reviewForm").dataset.eventId = eventId;
    } catch (error) {
        list.innerHTML = `<p class="empty-hint">Could not load reviews.</p>`;
    }
}

function renderSpotlight() {
    if (!$("#spotlightCard")) return;
    const event = state.events.find(item => item.status === "UPCOMING" && item.availableSeats > 0);
    if (!event) return;
    const hasImage = Boolean(event.imageUrl);
    const styleAttr = "";   // background set below via the DOM, never built into HTML
    $("#spotlightCard").innerHTML = `<div class="spotlight-date ${hasImage ? "has-image" : ""}"${styleAttr}><span>${new Date(event.eventDate).getDate()}</span><strong>${new Date(event.eventDate).toLocaleString("en", { month: "long" }).toUpperCase()}</strong></div><div><span class="tag">Featured event</span><h2>${escapeHtml(event.name)}</h2><p>${escapeHtml(event.venue)} · ${dateTime.format(new Date(event.eventDate))}</p></div>`;
    if (hasImage && /^\/media\/\d{1,18}$/.test(event.imageUrl)) {
        $("#spotlightCard .spotlight-date").style.backgroundImage = `url("${event.imageUrl}")`;
    }
}

function beginBooking(eventId) {
    if (!state.user) {
        // No account needed up front: name, email and phone, then a code from their inbox.
        return openEmailCode({ eventId });
    }
    const event = findEvent(eventId);
    if (!event) return;
    if (!registrationState(event).open) return toast("Registration for this event is closed", "error");
    const form = $("#bookingForm");
    form.elements.eventId.value = event.id;
    form.elements.seatsRequired.value = 1;
    form.elements.seatsRequired.max = Math.min(10, event.availableSeats);
    form.dataset.price = event.ticketPrice;
    const free = Number(event.ticketPrice) === 0;
    const submit = form.querySelector('button[type="submit"]');
    submit.textContent = submit.dataset.label = event.requiresApproval ? "Send registration" : free ? "RSVP - it's free" : "Hold seats";
    $("#bookingEventName").textContent = event.name;
    $("#bookingEventMeta").textContent = `${whenLabel(event.eventDate)} · ${event.venue}`;
    renderBookingQuestions(event.questions || []);
    form.dataset.questions = JSON.stringify(event.questions || []);
    renderSubEventPicker(event);
    updateBookingTotal();
    openModal("bookingModal");
}

/** A fest: one checkbox per sub-event, with its time, price and seats left. Full ones can't be ticked. */
function renderSubEventPicker(event) {
    const subs = event.subEvents || [];
    $("#bookingSubEvents").classList.toggle("hidden", !subs.length);
    $("#bookingSubEventList").innerHTML = subs.map(s => {
        const full = s.availableSeats <= 0;
        const price = Number(s.price) === 0 ? "Free" : money.format(s.price);
        const seats = full ? "Full" : s.availableSeats <= 10 ? `${s.availableSeats} left` : `${s.availableSeats} seats`;
        return `<label class="sub-event-option ${full ? "is-full" : ""}">
            <input type="checkbox" name="subEvent" value="${s.id}" data-price="${Number(s.price)}" ${full ? "disabled" : ""}>
            <span class="sub-event-text"><strong>${escapeHtml(s.name)}</strong>${s.startsAt ? `<small>${dateTime.format(new Date(s.startsAt))}</small>` : ""}${s.description ? `<small>${escapeHtml(s.description)}</small>` : ""}</span>
            <span class="sub-event-side"><b>${price}</b><small class="${!full && s.availableSeats <= 10 ? "hot" : ""}">${seats}</small></span>
        </label>`;
    }).join("");
}

function chosenSubEvents(form) {
    return Array.from(form.querySelectorAll('input[name="subEvent"]:checked'));
}

function updateBookingTotal() {
    const form = $("#bookingForm");
    const perSeat = Number(form.dataset.price || 0)
        + chosenSubEvents(form).reduce((sum, box) => sum + Number(box.dataset.price || 0), 0);
    const total = perSeat * Number(form.elements.seatsRequired.value || 0);
    $("#bookingTotal").textContent = total === 0 ? "Free" : money.format(total);
    const event = findEvent(Number(form.elements.eventId.value));
    if (event && (event.subEvents || []).length && !event.requiresApproval) {
        const submit = form.querySelector('button[type="submit"]');
        submit.textContent = submit.dataset.label = !chosenSubEvents(form).length ? "Choose an event"
            : total === 0 ? "RSVP - it's free" : "Hold seats";
    }
}

async function loadBookings() {
    if (!state.user) return;
    try {
        state.bookings = await api("/api/bookings");
        renderBookings();
    } catch (error) {
        toast(error.message, "error");
    }
}

// Opens the provider's checkout and resolves with { orderId, paymentId, signature },
// or null if the user backed out. This is the ONLY provider-specific function in the page.
async function openCheckout(order) {
    if (order.provider === "fake") {
        const ok = window.confirm(
            `Simulated checkout (fake provider)\n\nPay ${money.format(order.amount)} for booking ${order.bookingRef}?`);
        if (!ok) return null;
        return api("/api/dev/payments/simulate", {
            method: "POST",
            body: JSON.stringify({ orderId: order.orderId })
        });
    }
    if (order.provider === "razorpay") return openRazorpay(order);
    throw new Error(`Payment provider "${order.provider}" is not supported by this page yet`);
}

let razorpayScript = null;
function loadRazorpay() {
    if (window.Razorpay) return Promise.resolve();
    razorpayScript ??= new Promise((resolve, reject) => {
        const script = document.createElement("script");
        script.src = "https://checkout.razorpay.com/v1/checkout.js";
        script.async = true;
        script.onload = resolve;
        script.onerror = () => { razorpayScript = null; reject(new Error("Couldn't load the payment window. Check your connection and try again.")); };
        document.head.appendChild(script);
    });
    return razorpayScript;
}

// Razorpay Standard Checkout. The server re-checks everything this returns: the signature, and then
// the payment itself through Razorpay's API, so nothing here is trusted.
async function openRazorpay(order) {
    await loadRazorpay();
    const booking = state.bookings.find(b => b.bookingRef === order.bookingRef);
    // Close the popup a little before the seat hold runs out, so nobody pays for released seats.
    const secondsLeft = order.expiresAt ? Math.floor((new Date(order.expiresAt) - Date.now()) / 1000) - 20 : 600;
    if (secondsLeft < 30) throw new Error("Your seat hold has almost run out. Please book again.");
    return new Promise(resolve => {
        let settled = false;
        const finish = value => { if (!settled) { settled = true; resolve(value); } };
        const checkout = new window.Razorpay({
            key: order.keyId,
            order_id: order.orderId,
            amount: Math.round(Number(order.amount) * 100),
            currency: order.currency,
            name: "Evently",
            description: booking?.eventName || `Booking ${order.bookingRef}`,
            prefill: { name: state.user?.name || "", email: state.user?.email || "", contact: state.user?.phone || "" },
            notes: { booking_ref: order.bookingRef },
            theme: { color: "#101418" },
            timeout: secondsLeft,
            retry: { enabled: true },
            handler: response => finish({
                orderId: response.razorpay_order_id,
                paymentId: response.razorpay_payment_id,
                signature: response.razorpay_signature
            }),
            modal: { ondismiss: () => finish(null), confirm_close: true }
        });
        // A declined attempt keeps the window open so the attendee can try another method.
        checkout.on("payment.failed", response => {
            toast(response?.error?.description || "Payment failed. Try another method.", "error");
        });
        checkout.open();
    });
}

async function payForBooking(bookingRef, button) {
    button.disabled = true;
    try {
        const base = `/api/bookings/${encodeURIComponent(bookingRef)}/payment`;
        const order = await api(base, { method: "POST" });
        if (!order.paymentRequired) {
            sound.play("success");
            toast("This event is free - your booking is confirmed");
            return;
        }
        const payment = await openCheckout(order);
        if (!payment) {
            toast("Payment cancelled. Your seats stay held until the timer runs out.", "error");
            return;
        }
        try {
            await api(`${base}/verify`, {
                method: "POST",
                body: JSON.stringify({
                    orderId: payment.orderId,
                    paymentId: payment.paymentId,
                    signature: payment.signature
                })
            });
        } catch (error) {
            // The money may already be taken. Razorpay's webhook (or reconciliation) will still
            // confirm the booking, or refund it, so don't tell the attendee it failed outright.
            // A clear answer from our server (bad signature, paid too late and refunded...) is shown as is.
            if (error.status && error.status < 500) throw error;
            toast("Payment received. Your booking will confirm automatically in a few minutes; check your email.");
            return;
        }
        sound.play("success");
        toast("Payment received - booking confirmed!");
    } catch (error) {
        toast(error.message, "error");
    } finally {
        button.disabled = false;
        await Promise.all([loadBookings(), loadEvents()]);
    }
}

function bookingCard(booking) {
    const ref = escapeHtml(booking.bookingRef);
    const isConfirmed = booking.status === "CONFIRMED";
    const payable = booking.status === "PENDING" || booking.status === "PAYMENT_PENDING";
    const upcoming = isUpcomingBooking(booking);

    const expiryNote = payable && booking.expiresAt
        ? `<small class="expiry-note">Pay before ${dateTime.format(new Date(booking.expiresAt))}</small>`
        : "";

    // No Cancel on paid bookings until refunds exist.
    const freeRsvp = isConfirmed && Number(booking.totalAmount) === 0 && upcoming && !booking.checkedInAt;
    const certificate = booking.certificateAvailable
        ? `<button class="button button-primary compact" data-my-certificates="${ref}">Certificate</button>` : "";
    const actions = isConfirmed
        ? `${certificate}<button class="button button-outline compact" data-ticket="${ref}">View ticket</button>${freeRsvp ? `
           <button class="button button-danger compact" data-cancel-booking="${ref}">Cancel RSVP</button>` : ""}`
        : booking.status === "APPLIED" && upcoming
        ? `<button class="button button-danger compact" data-cancel-booking="${ref}" data-confirm="Withdraw your registration?">Withdraw</button>`
        : payable && upcoming
        ? `<button class="button button-primary compact" data-pay-booking="${ref}">Pay now</button>
           <button class="button button-danger compact" data-cancel-booking="${ref}">Release</button>`
        : "";
    const when = booking.eventDate ? whenLabel(booking.eventDate) : "";
    const attended = booking.checkedInAt ? `<span class="attended">Checked in</span>` : "";

    const price = Number(booking.totalAmount) === 0 ? "Free" : money.format(booking.totalAmount);
    // Three lines, one size each: what, when and where, then seats, price and reference.
    return `<article class="booking-item ${upcoming ? "" : "is-past"}">
        <div class="booking-main">
            <div class="booking-tags"><span class="status ${bookingStatusClass(booking.status)}">${bookingStatusLabels[booking.status] || booking.status}</span>${attended}</div>
            <h3>${escapeHtml(booking.eventName)}</h3>
            ${when ? `<p class="booking-when">${when}${booking.eventVenue ? " · " + escapeHtml(booking.eventVenue) : ""}</p>` : ""}
            ${booking.subEvents ? `<p class="booking-subevents">${escapeHtml(booking.subEvents)}</p>` : ""}
            <p class="booking-meta">${booking.seatsBooked} seat${booking.seatsBooked === 1 ? "" : "s"} · <b>${price}</b> · Ref ${ref}</p>
            ${expiryNote}
        </div>
        ${actions ? `<div class="booking-actions">${actions}</div>` : ""}
    </article>`;
}

function renderBookings() {
    const time = b => b.eventDate ? new Date(b.eventDate).getTime() : new Date(b.bookedAt).getTime();
    const upcoming = state.bookings.filter(isUpcomingBooking).sort((a, b) => time(a) - time(b));
    const past = state.bookings.filter(b => !isUpcomingBooking(b)).sort((a, b) => time(b) - time(a));
    $("#upcomingCount").textContent = upcoming.length;
    $("#pastCount").textContent = past.length;
    $("#menuBookingsSub").textContent = upcoming.length
        ? `${upcoming.length} upcoming · ${past.length} past`
        : "Tickets, upcoming and past events";

    const tab = state.bookingTab || "upcoming";
    $$("[data-booking-tab]").forEach(b => {
        const on = b.dataset.bookingTab === tab;
        b.classList.toggle("active", on);
        b.setAttribute("aria-selected", String(on));
    });
    const shown = tab === "upcoming" ? upcoming : past;
    const markup = shown.length ? shown.map(bookingCard).join("")
        : tab === "upcoming"
        ? `<div class="empty-state"><strong>Nothing booked yet</strong><span>Events you register for will show up here, with your ticket.</span><a class="button button-outline compact" href="#events">Explore events</a></div>`
        : `<div class="empty-state"><strong>No past bookings</strong><span>Events you've attended or cancelled will be kept here.</span></div>`;

    $("#bookingList").innerHTML = markup;
    renderAdminStats();
}

async function loadManagedEvents() {
    const role = state.user?.role;
    if (role !== "ADMIN" && role !== "ORGANIZER") { state.managedEvents = []; return; }
    try {
        const path = role === "ADMIN" ? "/api/admin/events?size=50" : "/api/organizer/events?size=50";
        state.managedEvents = (await api(path)).content;
    } catch (error) {
        toast(error.message, "error");
        state.managedEvents = [];
    }
    renderAdminEvents();
}

function renderAdminStats() {
    if (state.user?.role !== "ADMIN") return;
    const confirmed = state.bookings.filter(b => b.status === "CONFIRMED");
    const pending = state.bookings.filter(b => b.status === "PENDING" || b.status === "PAYMENT_PENDING");
    const cancelled = state.bookings.filter(b => b.status === "CANCELLED");
    $("#statTotalEvents").textContent = state.managedEvents.length;
    $("#statTotalBookings").textContent = state.bookings.length;
    $("#statRevenue").textContent = money.format(confirmed.reduce((t, b) => t + Math.round(b.totalAmount * 100), 0) / 100);
    $("#statConfirmed").textContent = confirmed.length;
    $("#statPending").textContent = pending.length;
    $("#statCancelled").textContent = cancelled.length;

    const live = state.managedEvents.filter(event => event.approvalStatus === "APPROVED");
    if (!live.length) {
        $("#seatsSoldTable").innerHTML = `<p class="empty-hint">No live events yet.</p>`;
        return;
    }
    $("#seatsSoldTable").innerHTML = `<table class="seats-table"><thead><tr><th>Event</th><th>Sold</th><th>Total</th><th>% full</th></tr></thead><tbody>${
        live.map(event => {
            const sold = event.totalSeats - event.availableSeats;
            const pct = event.totalSeats ? Math.round((sold / event.totalSeats) * 100) : 0;
            return `<tr><td>${escapeHtml(event.name)}</td><td>${sold}</td><td>${event.totalSeats}</td><td>${pct}%</td></tr>`;
        }).join("")
    }</tbody></table>`;
}

function renderReviewQueue() {
    if (state.user?.role !== "ADMIN") return;
    const queue = state.managedEvents.filter(event => event.approvalStatus === "PENDING");
    $("#reviewCount").textContent = `${queue.length} event${queue.length === 1 ? "" : "s"}`;
    $("#reviewList").innerHTML = queue.length
        ? queue.map(event => `<article class="admin-event"><div><h4>${escapeHtml(event.name)}</h4><p>${escapeHtml(event.venue)}${event.city ? `, ${escapeHtml(event.city)}` : ""} · ${dateTime.format(new Date(event.eventDate))} · ${event.totalSeats} seats · ${Number(event.ticketPrice) === 0 ? "Free" : money.format(event.ticketPrice)}</p>${event.description ? `<p>${escapeHtml(event.description.slice(0, 200))}</p>` : ""}</div><div class="admin-event-actions"><button class="button button-primary compact" data-approve-event="${event.id}">Approve</button><button class="button button-danger compact" data-reject-event="${event.id}">Reject</button></div></article>`).join("")
        : `<p class="empty-hint">Nothing waiting for review.</p>`;
}

function renderAdminEvents() {
    const role = state.user?.role;
    if (role !== "ADMIN" && role !== "ORGANIZER") return;
    const events = state.managedEvents;
    $("#adminEventCount").textContent = `${events.length} event${events.length === 1 ? "" : "s"}`;
    $("#adminEventList").innerHTML = events.length ? events.map(event => `<article class="admin-event"><div><h4>${escapeHtml(event.name)}</h4><p class="admin-event-meta">${hostStateBadge(event)}<span>${dateTime.format(new Date(event.eventDate))} · ${escapeHtml(event.venue)} · ${event.totalSeats - event.availableSeats}/${event.totalSeats} booked</span></p>${event.approvalStatus === "REJECTED" && event.rejectionReason ? `<p class="rejection-note">Reviewer note: ${escapeHtml(event.rejectionReason)}</p>` : ""}</div><div class="admin-event-actions">${event.approvalStatus === "APPROVED" && event.status !== "CANCELLED" ? `<button class="button button-primary compact" data-checkin-event="${event.id}">Door</button><button class="button button-outline compact" data-registrations-event="${event.id}">Registrations</button><button class="button button-outline compact" data-certificates-event="${event.id}">Certificates</button>` : ""}${event.status === "UPCOMING" ? `<button class="button button-outline compact" data-edit-event="${event.id}">${event.approvalStatus === "REJECTED" ? "Fix and resubmit" : "Edit"}</button><button class="text-button danger-link" data-cancel-event="${event.id}">Cancel</button>` : ""}</div></article>`).join("") : `<p class="empty-hint">${role === "ORGANIZER" ? "You haven't created an event yet." : "No events yet."}</p>`;
    renderReviewQueue();
    renderAdminStats();
}

function editEvent(id) {
    const event = state.managedEvents.find(item => item.id === Number(id));
    if (!event) return;
    state.editingEventId = event.id;
    const form = $("#eventForm");
    form.elements.name.value = event.name;
    form.elements.venue.value = event.venue;
    form.elements.city.value = event.city || "";
    form.elements.eventDate.value = event.eventDate.slice(0, 16);
    form.elements.ticketPrice.value = event.ticketPrice;
    form.elements.totalSeats.value = event.totalSeats;
    form.elements.totalSeats.disabled = true;
    form.elements.category.value = event.category || "OTHER";
    showPosterPreview(event.imageUrl || "");
    form.elements.imageUrl.value = event.imageUrl || "";
    form.elements.description.value = event.description || "";
    renderQuestionBuilder(event.questions || []);
    renderSubEventBuilder(event.subEvents || []);
    form.elements.requiresApproval.checked = Boolean(event.requiresApproval);
    form.elements.registrationDeadline.value = event.registrationDeadline ? event.registrationDeadline.slice(0, 16) : "";
    form.elements.certificates.value = event.certificates || "OFF";
    form.elements.certificateSignatory.value = event.certificateSignatory || "";
    syncCertificateFields();
    syncApprovalAvailability();
    openEventForm();
    $("#eventFormTitle").textContent = "Edit event";
    $("#eventSubmit").textContent = "Save changes";
    $("#eventSubmit").dataset.label = "Save changes";
    form.scrollIntoView({ behavior: "smooth", block: "start" });
}

function resetEventForm() {
    state.editingEventId = null;
    const form = $("#eventForm");
    form.reset();
    form.elements.totalSeats.disabled = false;
    form.elements.totalSeats.value = 100;
    form.elements.ticketPrice.value = 0;
    showPosterPreview("");
    renderQuestionBuilder([]);
    renderSubEventBuilder([]);
    syncCertificateFields();
    syncApprovalAvailability();
    $("#eventFormTitle").textContent = "Create an event";
    const submitLabel = state.user?.role === "ORGANIZER" ? "Submit for review" : "Publish event";
    $("#eventSubmit").textContent = submitLabel;
    $("#eventSubmit").dataset.label = submitLabel;
    $("#adminLayout").classList.add("form-closed");
}

/** The create/edit form stays folded away until an organizer asks for it, so their events come first. */
function openEventForm() {
    $("#adminLayout").classList.remove("form-closed");
}

document.addEventListener("click", async event => {
    const open = event.target.closest("[data-open]");
    const switchTo = event.target.closest("[data-switch]");
    const book = event.target.closest("[data-book]");
    const view = event.target.closest("[data-view]");
    const wishlistToggle = event.target.closest("[data-wishlist]");
    const wishlistRemove = event.target.closest("[data-wishlist-remove]");
    const cancelBooking = event.target.closest("[data-cancel-booking]");
    const ticketBtn = event.target.closest("[data-ticket]");
    const edit = event.target.closest("[data-edit-event]");
    const cancelEvent = event.target.closest("[data-cancel-event]");
    const chip = event.target.closest("[data-category]");
    const shareAction = event.target.closest("[data-share-action]");
    if (open) openModal(open.dataset.open);
    if (event.target.closest("[data-close]")) closeModals();
    if (switchTo) { closeModals(); openModal(switchTo.dataset.switch); }
    if (book) { beginBooking(book.dataset.book); return; }
    if (wishlistToggle) { toggleWishlist(wishlistToggle.dataset.wishlist); return; }
    if (wishlistRemove) { toggleWishlist(wishlistRemove.dataset.wishlistRemove); return; }
    if (view) { openEventDetails(view.dataset.view); return; }
    if (ticketBtn) { openTicket(ticketBtn.dataset.ticket); return; }
    if (edit) editEvent(edit.dataset.editEvent);
    if (chip) {
        state.activeCategory = state.activeCategory === chip.dataset.category ? "" : chip.dataset.category;
        $$("#categoryChips .chip").forEach(c => {
            const on = c.dataset.category === state.activeCategory;
            c.classList.toggle("active", on);
            c.setAttribute("aria-pressed", String(on));
        });
        loadEvents();
    }
    if (event.target.id === "detailsWishlistButton" || event.target.closest("#detailsWishlistButton")) {
        if (state.viewingEventId) toggleWishlist(state.viewingEventId);
        return;
    }
    if (event.target.closest("#detailsShareButton")) {
        const eventData = findEvent(state.viewingEventId);
        if (!eventData) return;
        // Phones get the native share sheet (WhatsApp, Instagram, ...); desktops get the popover.
        if (navigator.share && matchMedia("(pointer: coarse)").matches) {
            navigator.share({ title: eventData.name, text: `${eventData.name} on Evently`, url: eventUrl(eventData) }).catch(() => {});
        } else {
            openSharePopover(event.target.closest("#detailsShareButton"), eventData);
        }
        return;
    }
    if (shareAction && shareEventContext) {
        const url = eventUrl(shareEventContext);
        if (shareAction.dataset.shareAction === "copy") {
            navigator.clipboard.writeText(url).then(() => toast("Event link copied")).catch(() => toast("Could not copy link", "error"));
        } else {
            window.open(`https://wa.me/?text=${encodeURIComponent(`${shareEventContext.name} — ${url}`)}`, "_blank");
        }
        closeSharePopover();
        return;
    }
    if (!event.target.closest("#sharePopover") && !event.target.closest("#detailsShareButton")) closeSharePopover();
    if (cancelBooking && confirm(cancelBooking.dataset.confirm || "Cancel this booking and release its seats?")) {
        try { await api(`/api/bookings/${cancelBooking.dataset.cancelBooking}`, { method: "DELETE" }); sound.play("cancel"); toast(cancelBooking.dataset.confirm ? "Registration withdrawn" : "Booking cancelled"); await Promise.all([loadBookings(), loadEvents()]); } catch (error) { toast(error.message, "error"); }
    }
    const payBooking = event.target.closest("[data-pay-booking]");

    if (payBooking) {
        await payForBooking(payBooking.dataset.payBooking, payBooking);
    }
    if (cancelEvent && confirm("Cancel this event? All bookings are cancelled and everyone who paid gets a full refund to their original payment method.")) {
        try { await api(`/api/events/${cancelEvent.dataset.cancelEvent}`, { method: "DELETE" }); toast("Event cancelled"); await loadEvents(); } catch (error) { toast(error.message, "error"); }
    }
});

$("#loginForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget; setBusy(form, true);
    try {
        await login(form.elements.email.value, form.elements.password.value, form.elements.totp.value.trim());
        form.elements.totp.value = "";
        $("#loginTotpField").classList.add("hidden");
    } catch (error) {
        // Admin with two-step sign-in: the password was right, now ask for the app code.
        if (error.totpNeeded) {
            $("#loginTotpField").classList.remove("hidden");
            form.elements.totp.value = "";
            form.elements.totp.focus();
        }
        toast(error.message, "error");
    }
    finally { setBusy(form, false); }
});

$("#registerForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget;
    const data = Object.fromEntries(new FormData(form));
    if (data.password !== data.confirmPassword) {
        form.elements.confirmPassword.setCustomValidity("Passwords do not match");
        form.reportValidity();
        form.elements.confirmPassword.setCustomValidity("");
        form.elements.confirmPassword.focus();
        return;
    }
    delete data.confirmPassword;
    setBusy(form, true);
    try {
        await api("/api/users", { method: "POST", auth: false, body: JSON.stringify(data) });
        form.reset();
        closeModals();
        $("#otpForm").elements.email.value = data.email;
        $("#otpEmailDisplay").textContent = data.email;
        openModal("otpModal");
        toast("Check your email for a verification code");
    }
    catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#otpForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget;
    setBusy(form, true);
    try {
        const result = await api("/api/auth/verify-otp", {
            method: "POST", auth: false,
            body: JSON.stringify({ email: form.elements.email.value, otp: form.elements.otp.value })
        });
        form.reset();
        applySession(result);
    }
    catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#resendOtpBtn").addEventListener("click", async () => {
    const button = $("#resendOtpBtn");
    const email = $("#otpForm").elements.email.value;
    if (!email) return;
    button.disabled = true;
    try {
        await api("/api/auth/resend-otp", { method: "POST", auth: false, body: JSON.stringify({ email }) });
        toast("A new code is on its way");
    }
    catch (error) { toast(error.message, "error"); }
    finally { setTimeout(() => { button.disabled = false; }, 5000); }
});

$("#forgotPasswordForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget;
    const email = form.elements.email.value;
    setBusy(form, true);
    try {
        await api("/api/auth/forgot-password", { method: "POST", auth: false, body: JSON.stringify({ email }) });
        form.reset();
        closeModals();
        $("#resetPasswordForm").elements.email.value = email;
        $("#resetEmailDisplay").textContent = email;
        openModal("resetPasswordModal");
        // Deliberately the same message whether or not the email is
        // registered — the backend never reveals that distinction either,
        // so the UI shouldn't leak it back via a different message.
        toast("If that email is registered, a reset code is on its way");
    }
    catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#resetPasswordForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget;
    setBusy(form, true);
    try {
        await api("/api/auth/reset-password", {
            method: "POST", auth: false,
            body: JSON.stringify({
                email: form.elements.email.value,
                otp: form.elements.otp.value,
                newPassword: form.elements.newPassword.value
            })
        });
        form.reset();
        closeModals();
        toast("Password reset. You can log in with your new password now.");
        openModal("loginModal");
    }
    catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#resendResetBtn").addEventListener("click", async () => {
    const button = $("#resendResetBtn");
    const email = $("#resetPasswordForm").elements.email.value;
    if (!email) return;
    button.disabled = true;
    try {
        await api("/api/auth/forgot-password", { method: "POST", auth: false, body: JSON.stringify({ email }) });
        toast("If that email is registered, a new code is on its way");
    }
    catch (error) { toast(error.message, "error"); }
    finally { setTimeout(() => { button.disabled = false; }, 5000); }
});

// One Idempotency-Key per booking attempt: reused if the same request is retried,
// replaced when the user changes the event or seat count.
let bookingAttempt = null;
function idempotencyKeyFor(eventId, seats, answers = {}) {
    // A retry of the same submission reuses its key; changed answers are a new submission.
    const signature = `${eventId}:${seats}:${JSON.stringify(answers)}`;
    if (!bookingAttempt || bookingAttempt.signature !== signature) {
        bookingAttempt = { signature, key: crypto.randomUUID() };
    }
    return bookingAttempt.key;
}

$("#bookingForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget; setBusy(form, true);
    try {
        const eventId = Number(form.elements.eventId.value);
        const seats = Number(form.elements.seatsRequired.value);
        const answers = collectBookingAnswers(form);
        const subEventIds = chosenSubEvents(form).map(box => Number(box.value));
        if (!$("#bookingSubEvents").classList.contains("hidden") && !subEventIds.length) {
            throw new Error("Choose at least one event to register for");
        }
        const booking = await api("/api/bookings", {
            method: "POST",
            headers: { "Idempotency-Key": idempotencyKeyFor(eventId, seats, { answers, subEventIds }) },
            body: JSON.stringify({ userId: state.user.id, eventId, seatsRequired: seats, answers, subEventIds })
        });
        bookingAttempt = null;
        closeModals();
        await Promise.all([loadBookings(), loadEvents()]);
        sound.play("success");
        if (booking.status === "APPLIED") {
            toast("Registration sent. We'll email you when the organizer decides.");
        } else if (booking.status === "CONFIRMED") {
            toast("You're in! Your ticket is ready.");
            openTicket(booking.bookingRef);
        } else {
            toast("Seats held - complete payment to confirm your booking");
        }
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#profileForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget; setBusy(form, true);
    try {
        const updated = await api("/api/users/me", { method: "PUT", body: JSON.stringify({ name: form.elements.name.value, phone: form.elements.phone.value,
            hostName: $("#hostNameField").classList.contains("hidden") ? null : form.elements.hostName.value }) });
        state.user = { ...state.user, ...updated };
        updateSessionUi();
        toast("Profile updated");
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#passwordForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget;
    if (form.elements.newPassword.value !== form.elements.confirmPassword.value) {
        form.elements.confirmPassword.setCustomValidity("Passwords do not match");
        form.reportValidity();
        form.elements.confirmPassword.setCustomValidity("");
        return;
    }
    setBusy(form, true);
    try {
        await api("/api/users/me/password", { method: "PUT", body: JSON.stringify({ currentPassword: form.elements.currentPassword.value, newPassword: form.elements.newPassword.value }) });
        form.reset();
        // Changing the password revokes every existing session, including this one.
        logout(false);
        toast("Password updated. Please log in with your new password.");
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#reviewForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget; setBusy(form, true);
    const eventId = form.dataset.eventId;
    try {
        await api(`/api/events/${eventId}/reviews`, { method: "POST", body: JSON.stringify({ rating: Number(form.elements.rating.value), comment: form.elements.comment.value || null }) });
        toast("Thanks for your review!");
        form.reset();
        await loadReviews(Number(eventId));
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#eventForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget; setBusy(form, true);
    const raw = Object.fromEntries(new FormData(form));
    const payload = {
        name: raw.name, venue: raw.venue, city: raw.city || null, eventDate: raw.eventDate,
        ticketPrice: Number(raw.ticketPrice), category: raw.category || null,
        imageUrl: raw.imageUrl || null, description: raw.description || null,
        questions: collectQuestions(),
        subEvents: collectSubEvents(),
        requiresApproval: form.elements.requiresApproval.checked && Number(raw.ticketPrice) === 0,
        registrationDeadline: raw.registrationDeadline || null,
        certificates: raw.certificates || "OFF",
        certificateSignatory: raw.certificates && raw.certificates !== "OFF" ? (raw.certificateSignatory || "") : ""
    };
    if (!state.editingEventId) payload.totalSeats = Number(raw.totalSeats);
    try {
        const before = state.editingEventId ? state.managedEvents.find(e => e.id === Number(state.editingEventId)) : null;
        const saved = await api(state.editingEventId ? `/api/events/${state.editingEventId}` : "/api/events", { method: state.editingEventId ? "PUT" : "POST", body: JSON.stringify(payload) });
        const organizerFlow = state.user?.role === "ORGANIZER";
        const backToReview = organizerFlow && saved?.approvalStatus === "PENDING" && before?.approvalStatus === "APPROVED";
        const moved = before && saved && (before.eventDate !== saved.eventDate || before.venue !== saved.venue
            || (before.city || "") !== (saved.city || ""));
        const told = moved ? " Everyone with a ticket was emailed about the change." : "";
        toast(state.editingEventId
            ? (backToReview ? "Saved. Changes go back to review, so the event is hidden until approved." + told
                : (organizerFlow ? "Saved. Rejected events are re-submitted for review." : "Event updated") + told)
            : (organizerFlow ? "Submitted for review. You'll see it go live once approved." : "Event published"));
        resetEventForm(); await loadEvents();
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

const debouncedLoadEvents = debounce(loadEvents);
$("#eventSearch").addEventListener("input", debouncedLoadEvents);
$("#availabilityFilter").addEventListener("change", loadEvents);
$("#dateFilter").addEventListener("change", loadEvents);
$("#minPriceFilter").addEventListener("input", debouncedLoadEvents);
$("#maxPriceFilter").addEventListener("input", debouncedLoadEvents);
$("#clearFilters").addEventListener("click", clearAllFilters);
$("#emptyClearFilters").addEventListener("click", clearAllFilters);
$("#detailsBookButton").addEventListener("click", () => {
    if (!state.viewingEventId) return;
    closeModals();
    beginBooking(state.viewingEventId);
});
$("#bookingForm").elements.seatsRequired.addEventListener("input", updateBookingTotal);
$("#bookingSubEventList").addEventListener("change", updateBookingTotal);
$("#logoutButton").addEventListener("click", () => logout());
$("#cancelEdit").addEventListener("click", resetEventForm);
// Volunteers have nothing behind the scanner to go back to, so Escape does nothing for them.
document.addEventListener("keydown", event => { if (event.key === "Escape" && !scanner.doorToken) closeModals(); });

function applyTheme(theme) {
    if (theme === "dark") {
        document.documentElement.setAttribute("data-theme", "dark");
    } else {
        document.documentElement.removeAttribute("data-theme");
    }
    const btn = $("#themeToggle");
    btn.textContent = theme === "dark" ? "☀️" : "🌙";
    btn.setAttribute("aria-pressed", String(theme === "dark"));
    localStorage.setItem("evently_theme", theme);
    const darkSetting = $("#darkSetting");
    if (darkSetting) darkSetting.checked = theme === "dark";
}

function initTheme() {
    const saved = localStorage.getItem("evently_theme");
    const preferred = saved || "light";
    applyTheme(preferred);
}

$("#themeToggle").addEventListener("click", () => {
    const isDark = document.documentElement.getAttribute("data-theme") === "dark";
    applyTheme(isDark ? "light" : "dark");
});

function initGoogleSignIn() {
    if (!window.google?.accounts?.id) return;
    const clientId = window.GOOGLE_CLIENT_ID || "";
    if (!clientId || clientId.includes("YOUR_GOOGLE_CLIENT_ID")) return; // not configured yet
    google.accounts.id.initialize({ client_id: clientId, callback: handleGoogleCredential });
    ["googleSignInLogin", "googleSignInRegister"].forEach(id => {
        const el = document.getElementById(id);
        if (el) google.accounts.id.renderButton(el, { theme: "outline", size: "large", width: 320 });
    });
}

async function handleGoogleCredential(response) {
    try {
        const result = await api("/api/auth/google", {
            method: "POST", auth: false, body: JSON.stringify({ credential: response.credential })
        });
        state.token = result.token;
        state.user = result.user;
        sessionStorage.setItem("evently_token", result.token);
        updateSessionUi();
        closeModals();
        await Promise.all([loadBookings(), loadWishlist()]);
        toast(`Welcome, ${state.user.name}`);
    } catch (error) {
        toast(error.message, "error");
    }
}

window.addEventListener("load", initGoogleSignIn);

setupPasswordToggles();
initTheme();
updateSessionUi();
loadCategories();
initCity();
loadEvents();
restoreSession().then(loadManagedEvents).then(() => {
    // Opened from a shared link like /e/42-tech-fest. Runs after the session is restored so an
    // organizer can preview their own event before it is approved.
    const deepLink = location.pathname.match(/^\/e\/(\d+)/);
    if (deepLink) openEventDetails(deepLink[1], { fromLink: true });
});

// ---- Organizer onboarding and moderation -------------------------------------------------
$("#organizerCta").addEventListener("click", async event => {
    const button = event.currentTarget;
    button.disabled = true;
    try {
        // The role is embedded in the token, so the server returns a fresh one.
        const result = await api("/api/auth/become-organizer", { method: "POST" });
        applySession(result);
        toast("You're an organizer now. Create your first event under Host.");
        location.hash = "#admin";
    } catch (error) { toast(error.message, "error"); }
    finally { button.disabled = false; }
});

document.addEventListener("click", async event => {
    const approve = event.target.closest("[data-approve-event]");
    const reject = event.target.closest("[data-reject-event]");
    if (!approve && !reject) return;
    try {
        if (approve) {
            await api(`/api/admin/events/${approve.dataset.approveEvent}/approve`, { method: "POST" });
            toast("Event approved and now live");
        } else {
            const reason = prompt("Why is this event being rejected? The organizer will see this note.");
            if (!reason || !reason.trim()) return;
            await api(`/api/admin/events/${reject.dataset.rejectEvent}/reject`, {
                method: "POST", body: JSON.stringify({ reason: reason.trim() })
            });
            toast("Event rejected");
        }
        await loadEvents();
    } catch (error) { toast(error.message, "error"); }
});

// ---- Door check-in ---------------------------------------------------------------------------
const scanner = { doorToken: null, eventId: null, stream: null, timer: null, busy: false, lastToken: null, lastAt: 0, attendees: [] };

function loadScriptOnce(src) {
    if (document.querySelector(`script[src="${src}"]`)) return Promise.resolve();
    return new Promise((resolve, reject) => {
        const script = document.createElement("script");
        script.src = src;
        script.onload = resolve;
        script.onerror = () => reject(new Error("Could not load the QR reader"));
        document.head.appendChild(script);
    });
}

async function openCheckIn(eventId) {
    const event = state.managedEvents.find(e => e.id === Number(eventId));
    if (!event) return;
    scanner.eventId = event.id;
    scanner.doorToken = null;
    // A fest: the attendee list can be one sub-event's participants (for that competition's desk).
    const subs = event.subEvents || [];
    $("#checkInCsvScope").classList.toggle("hidden", !subs.length);
    $("#checkInCsvScope").innerHTML = `<option value="">Everyone</option>` + subs.map(sub => `<option value="${sub.id}">${escapeHtml(sub.name)}</option>`).join("");
    $("#checkInModal").classList.remove("volunteer-mode", "volunteer-dead");
    $("#checkInVolunteerNote").textContent = "";
    $("#checkInEventName").textContent = event.name;
    $("#checkInResult").classList.add("hidden");
    $("#doorLinkCreated").classList.add("hidden");
    loadDoorLinks();
    $("#checkInManualForm").reset();
    $("#checkInSearch").value = "";
    openModal("checkInModal");
    refreshAttendees();
    startScanner();
}

async function refreshAttendees() {
    if (!scanner.eventId) return;
    if (scanner.doorToken) return refreshVolunteerCount();
    try {
        const list = await api(`/api/organizer/events/${scanner.eventId}/attendees`);
        scanner.attendees = list.attendees;
        $("#checkInCount").textContent = `${list.checkedInSeats} / ${list.seats}`;
        renderAttendees();
    } catch (error) { toast(error.message, "error"); }
}

function renderAttendees() {
    const term = $("#checkInSearch").value.trim().toLowerCase();
    const rows = scanner.attendees.filter(a => !term || a.name.toLowerCase().includes(term) || a.bookingRef.toLowerCase().includes(term));
    $("#checkInList").innerHTML = rows.length ? rows.map(a => `<div class="checkin-row ${a.checkedInAt ? "is-in" : ""}"><div><strong>${escapeHtml(a.name)}</strong><small>${escapeHtml(a.bookingRef)} · ${a.seats} seat${a.seats === 1 ? "" : "s"}</small></div><span>${a.checkedInAt ? `In ${new Intl.DateTimeFormat("en-IN", { timeStyle: "short" }).format(new Date(a.checkedInAt))}` : `<button type="button" class="button button-outline compact" data-checkin-ref="${escapeHtml(a.bookingRef)}">Check in</button>`}</span></div>`).join("")
        : `<p class="empty-hint">${scanner.attendees.length ? "No match." : "No confirmed bookings yet."}</p>`;
}

async function startScanner() {
    const note = $("#checkInCameraNote");
    const video = $("#checkInVideo");
    if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) {
        note.textContent = "The camera needs a secure (https) connection. You can still check people in by reference below.";
        return;
    }
    try {
        await loadScriptOnce("/js/vendor/jsQR.js");
        scanner.stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" }, audio: false });
        if (!scanner.eventId) { stopScanner(); return; }   // modal closed while waiting for permission
        video.srcObject = scanner.stream;
        await video.play();
        note.textContent = "Point the camera at the attendee's QR code.";
        scanner.timer = setInterval(scanFrame, 200);
    } catch (error) {
        note.textContent = error.name === "NotAllowedError"
            ? "Camera permission was denied. Allow it in your browser settings, or check people in by reference below."
            : `Camera unavailable (${error.message}). Check people in by reference below.`;
    }
}

function stopScanner() {
    clearInterval(scanner.timer);
    scanner.timer = null;
    scanner.stream?.getTracks().forEach(track => track.stop());
    scanner.stream = null;
    scanner.eventId = null;
    const video = document.getElementById("checkInVideo");
    if (video) video.srcObject = null;
}

function scanFrame() {
    const video = $("#checkInVideo");
    if (scanner.busy || !video.videoWidth || typeof jsQR !== "function") return;
    const canvas = $("#checkInCanvas");
    const scale = Math.min(1, 640 / video.videoWidth);   // smaller frames decode much faster on phones
    canvas.width = Math.round(video.videoWidth * scale);
    canvas.height = Math.round(video.videoHeight * scale);
    const ctx = canvas.getContext("2d", { willReadFrequently: true });
    ctx.drawImage(video, 0, 0, canvas.width, canvas.height);
    const code = jsQR(ctx.getImageData(0, 0, canvas.width, canvas.height).data, canvas.width, canvas.height, { inversionAttempts: "dontInvert" });
    if (!code?.data) return;
    // The same QR stays in view for a while; don't submit it again every frame.
    if (code.data === scanner.lastToken && Date.now() - scanner.lastAt < 4000) return;
    scanner.lastToken = code.data;
    scanner.lastAt = Date.now();
    submitCheckIn({ token: code.data });
}

async function submitCheckIn(payload) {
    if (!scanner.eventId || scanner.busy) return;
    scanner.busy = true;
    try {
        const result = scanner.doorToken
            ? await api("/api/door/check-in", { method: "POST", auth: false, headers: { "X-Door-Token": scanner.doorToken }, body: JSON.stringify(payload) })
            : await api(`/api/organizer/events/${scanner.eventId}/check-in`, { method: "POST", body: JSON.stringify(payload) });
        showCheckInResult(result);
        if (result.outcome === "ADMITTED") refreshAttendees();
    } catch (error) {
        showCheckInResult({ outcome: "INVALID", message: error.message });
    } finally {
        setTimeout(() => { scanner.busy = false; }, 1200);   // a moment to read the result
    }
}

function showCheckInResult(result) {
    const box = $("#checkInResult");
    const tone = result.outcome === "ADMITTED" ? "ok" : result.outcome === "ALREADY_CHECKED_IN" ? "warn" : "bad";
    const time = result.checkedInAt && result.outcome === "ALREADY_CHECKED_IN"
        ? ` at ${new Intl.DateTimeFormat("en-IN", { timeStyle: "short" }).format(new Date(result.checkedInAt))}` : "";
    box.className = `checkin-result tone-${tone}`;
    box.innerHTML = `<strong>${escapeHtml(result.message)}${time}</strong>${result.attendeeName ? `<span>${escapeHtml(result.attendeeName)} · ${escapeHtml(result.bookingRef)}</span>` : ""}`;
    if (sound.settings.moments) sound.play(tone === "ok" ? "admit" : "reject");
    else if (navigator.vibrate) navigator.vibrate(tone === "ok" ? 80 : [60, 60, 60]);
}

document.addEventListener("click", event => {
    const door = event.target.closest("[data-checkin-event]");
    const manual = event.target.closest("[data-checkin-ref]");
    if (door) openCheckIn(door.dataset.checkinEvent);
    if (manual) submitCheckIn({ bookingRef: manual.dataset.checkinRef });
});
$("#checkInManualForm").addEventListener("submit", event => {
    event.preventDefault();
    const ref = event.currentTarget.elements.bookingRef.value.trim();
    if (ref) submitCheckIn({ bookingRef: ref });
    event.currentTarget.reset();
});
$("#checkInSearch").addEventListener("input", renderAttendees);

// A paper backup for the door: fetched with the auth header, then saved as a file.
$("#checkInCsv").addEventListener("click", async () => {
    if (!scanner.eventId) return;
    try {
        const scope = $("#checkInCsvScope").value;
        const response = await fetch(`/api/organizer/events/${scanner.eventId}/attendees.csv${scope ? `?subEvent=${encodeURIComponent(scope)}` : ""}`, {
            headers: { Authorization: `Bearer ${state.token}` }
        });
        if (!response.ok) throw new Error(`Download failed (${response.status})`);
        const blob = await response.blob();
        const event = state.managedEvents.find(e => e.id === scanner.eventId);
        const link = document.createElement("a");
        link.href = URL.createObjectURL(blob);
        const part = scope ? (event?.subEvents || []).find(s => String(s.id) === scope)?.name : "";
        link.download = `${slugify(event?.name || "event")}${part ? "-" + slugify(part) : ""}-attendees.csv`;
        document.body.appendChild(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(link.href), 1000);
    } catch (error) { toast(error.message, "error"); }
});

/** Fetches a CSV with the sign-in header and saves it as a file. */
async function downloadCsv(path, filename) {
    return downloadFile(path, filename);
}

/** Downloads with the sign-in token. Shows the server's reason when it refuses. */
async function downloadFile(path, filename) {
    try {
        const response = await fetch(path, { headers: { Authorization: `Bearer ${state.token}` } });
        if (!response.ok) {
            const body = await response.json().catch(() => null);
            throw new Error(body?.message || `Download failed (${response.status})`);
        }
        const link = document.createElement("a");
        link.href = URL.createObjectURL(await response.blob());
        link.download = filename;
        document.body.appendChild(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(link.href), 1000);
    } catch (error) { toast(error.message, "error"); }
}

// ---- Certificates -----------------------------------------------------------------------------
/** "7KQ2M9XD3P" → "7KQ2M-9XD3P" */
function formatCertCode(code = "") {
    return code.length === 10 ? `${code.slice(0, 5)}-${code.slice(5)}` : code;
}

function syncCertificateFields() {
    const form = $("#eventForm");
    const on = form.elements.certificates.value !== "OFF";
    $("#certificateSignatoryField").classList.toggle("hidden", !on);
}
$("#certificatesMode").addEventListener("change", syncCertificateFields);

// Attendee: their certificates for one booking.
async function openMyCertificates(ref) {
    const booking = state.bookings.find(b => b.bookingRef === ref);
    $("#myCertEvent").textContent = booking?.eventName || "Your certificates";
    $("#myCertList").innerHTML = `<p class="empty-hint">Loading…</p>`;
    openModal("myCertificatesModal");
    try {
        const items = await api(`/api/bookings/${encodeURIComponent(ref)}/certificates`);
        $("#myCertList").innerHTML = items.length
            ? items.map(item => myCertificateRow(ref, item)).join("")
            : `<p class="empty-hint">No certificate for this event yet.</p>`;
    } catch (error) {
        $("#myCertList").innerHTML = `<p class="empty-hint">${escapeHtml(error.message)}</p>`;
    }
}

function myCertificateRow(ref, item) {
    const award = item.kind === "award";
    return `<article class="cert-item${award ? " is-award" : ""}">
        <div class="cert-item-text">
            <span class="cert-kind">${award ? "Certificate of achievement" : "Certificate of participation"}</span>
            ${award ? `<strong>${escapeHtml(item.title)}</strong>` : ""}
            <small>ID ${escapeHtml(formatCertCode(item.code))}</small>
        </div>
        <div class="cert-item-actions">
            <button class="button button-primary compact" type="button" data-cert-download="${escapeHtml(ref)}" data-code="${escapeHtml(item.code)}" data-file="${escapeHtml(item.fileName)}">Download PDF</button>
            <button class="text-button" type="button" data-cert-copy="${escapeHtml(item.code)}">Copy verify link</button>
        </div>
    </article>`;
}

// Organizer: settings, winners and the ZIP for one event.
const cert = { eventId: null, overview: null, attendees: [] };

async function openCertificates(eventId) {
    cert.eventId = Number(eventId);
    cert.overview = null;
    const event = state.managedEvents.find(e => e.id === cert.eventId);
    $("#certEventName").textContent = event ? `Certificates · ${event.name}` : "Certificates";
    $("#certSummary").textContent = "Loading…";
    $("#certAwards").classList.add("hidden");
    openModal("certificatesModal");
    await loadCertificates();
}

async function loadCertificates() {
    try {
        const [overview, door] = await Promise.all([
            api(`/api/organizer/events/${cert.eventId}/certificates`),
            api(`/api/organizer/events/${cert.eventId}/attendees`).catch(() => null)
        ]);
        cert.overview = overview;
        cert.attendees = door?.attendees || [];
        renderCertificates();
    } catch (error) {
        $("#certSummary").textContent = error.message;
    }
}

function renderCertificates() {
    const o = cert.overview;
    if (!o) return;
    const event = state.managedEvents.find(e => e.id === cert.eventId);
    const mode = o.mode || "OFF";
    const settings = $("#certSettingsForm");
    settings.elements.mode.value = mode;
    settings.elements.signatory.value = o.signatory || "";

    const people = n => `${n} ${n === 1 ? "person" : "people"}`;
    let summary;
    if (mode === "OFF") {
        summary = "Certificates are off. Turn them on and each attendee can download theirs from their ticket.";
    } else if (!o.eventStarted) {
        const when = event?.eventDate ? dateTime.format(new Date(event.eventDate)) : "the event";
        summary = mode === "CHECKED_IN"
            ? `Only people checked in at the door get one. They unlock when the event starts (${when}).`
            : `All ${people(o.confirmed)} registered will get one. They unlock when the event starts (${when}).`;
    } else {
        summary = mode === "CHECKED_IN"
            ? `${people(o.eligible)} checked in at the door ${o.eligible === 1 ? "has" : "have"} a certificate (of ${o.confirmed} registered).`
            : `${people(o.eligible)} ${o.eligible === 1 ? "has" : "have"} a certificate.`;
        summary += " They can download it from their ticket now.";
    }
    $("#certSummary").textContent = summary;

    const awardsOn = mode !== "OFF";
    $("#certAwards").classList.toggle("hidden", !awardsOn);
    $("#awardForm").classList.toggle("hidden", !o.eventStarted);
    $("#certAwardsHint").textContent = !o.eventStarted
        ? "Add winners once the event has started. Each winner gets a certificate of achievement too."
        : mode === "CHECKED_IN" ? "Winners need to have been checked in at the door." : "";
    const eligiblePeople = cert.attendees.filter(a => mode !== "CHECKED_IN" || a.checkedInAt);
    $("#awardPeople").innerHTML = eligiblePeople
        .map(a => `<option value="${escapeHtml(`${a.name} · ${a.bookingRef}`)}"></option>`).join("");
    const places = ["First place", "Second place", "Third place"];
    const subs = (event?.subEvents || []).map(s => s.name);
    const suggestions = subs.length ? subs.flatMap(name => places.map(p => `${p} – ${name}`)) : [...places, "Winner", "Runner-up"];
    $("#awardSuggestions").innerHTML = [...suggestions, "Best paper", "Special mention"]
        .map(text => `<option value="${escapeHtml(text)}"></option>`).join("");
    $("#awardList").innerHTML = o.awards.length ? o.awards.map(a => `<div class="award-row">
            <div><strong>${escapeHtml(a.attendeeName)}</strong><span>${escapeHtml(a.title)}</span></div>
            <small>ID ${escapeHtml(formatCertCode(a.code))}</small>
            <button class="text-button danger-link" type="button" data-remove-award="${a.id}" data-award-label="${escapeHtml(`${a.title} for ${a.attendeeName}`)}">Remove</button>
        </div>`).join("") : (o.eventStarted ? `<p class="empty-hint">No awards yet.</p>` : "");

    $("#certDownloadAll").disabled = !(awardsOn && o.eventStarted && (o.eligible > 0 || o.awards.length > 0));
}

$("#certSettingsForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    const mode = form.elements.mode.value;
    const was = cert.overview?.mode;
    if (was && was !== "OFF" && mode === "OFF" && cert.overview.eventStarted
        && !confirm("Turn certificates off? Certificates already downloaded will stop showing as valid when checked.")) {
        form.elements.mode.value = was;
        return;
    }
    setBusy(form, true);
    try {
        cert.overview = await api(`/api/organizer/events/${cert.eventId}/certificates`, {
            method: "PUT", body: JSON.stringify({ mode, signatory: form.elements.signatory.value })
        });
        const event = state.managedEvents.find(e => e.id === cert.eventId);
        if (event) { event.certificates = cert.overview.mode; event.certificateSignatory = cert.overview.signatory; }
        renderCertificates();
        toast("Certificate settings saved");
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#awardForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    const typed = form.elements.person.value.trim();
    // "Asha Rao · EVT-1A2B" from the list, or a reference typed straight in.
    const match = cert.attendees.find(a => `${a.name} · ${a.bookingRef}` === typed)
        || cert.attendees.find(a => a.bookingRef.toLowerCase() === typed.toLowerCase())
        || cert.attendees.filter(a => a.name.toLowerCase() === typed.toLowerCase()).at(0);
    const sameName = match ? cert.attendees.filter(a => a.name.toLowerCase() === typed.toLowerCase()).length : 0;
    if (!match) { toast("Pick someone from the list, or type their ticket reference", "error"); return; }
    if (sameName > 1) { toast("More than one person has that name: pick from the list", "error"); return; }
    setBusy(form, true);
    try {
        await api(`/api/organizer/events/${cert.eventId}/awards`, {
            method: "POST", body: JSON.stringify({ bookingRef: match.bookingRef, title: form.elements.title.value })
        });
        form.reset();
        toast(`Award added for ${match.name}`);
        await loadCertificates();
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#certDownloadAll").addEventListener("click", async event => {
    const button = event.currentTarget;
    const eventInfo = state.managedEvents.find(e => e.id === cert.eventId);
    button.disabled = true;
    const label = button.textContent;
    button.textContent = "Preparing…";
    try {
        await downloadFile(`/api/organizer/events/${cert.eventId}/certificates.zip`,
            `${slugify(eventInfo?.name || "event")}-certificates.zip`);
    } finally {
        button.textContent = label;
        renderCertificates();
    }
});

document.addEventListener("click", async event => {
    const openMine = event.target.closest("[data-my-certificates]");
    const openOrg = event.target.closest("[data-certificates-event]");
    const download = event.target.closest("[data-cert-download]");
    const copy = event.target.closest("[data-cert-copy]");
    const remove = event.target.closest("[data-remove-award]");
    if (openMine) openMyCertificates(openMine.dataset.myCertificates);
    if (openOrg) openCertificates(openOrg.dataset.certificatesEvent);
    if (download) {
        download.disabled = true;
        await downloadFile(`/api/bookings/${encodeURIComponent(download.dataset.certDownload)}/certificates/${encodeURIComponent(download.dataset.code)}`,
            download.dataset.file || "certificate.pdf");
        download.disabled = false;
    }
    if (copy) {
        const link = `${location.origin}/c/${copy.dataset.certCopy}`;
        try { await navigator.clipboard.writeText(link); toast("Verify link copied"); }
        catch { toast(link); }
    }
    if (remove) {
        if (!confirm(`Remove "${remove.dataset.awardLabel}"? Its certificate will stop showing as valid.`)) return;
        try {
            await api(`/api/organizer/events/${cert.eventId}/awards/${remove.dataset.removeAward}`, { method: "DELETE" });
            toast("Award removed");
            await loadCertificates();
        } catch (error) { toast(error.message, "error"); }
    }
});

// ---- Earnings (organizer) -------------------------------------------------------------------
const profileStatusLabels = { PENDING_REVIEW: "Being verified", VERIFIED: "Verified", REJECTED: "Needs changes" };
const payoutStatusLabels = { PENDING: "Processing", PAID: "Paid", CANCELLED: "Cancelled" };
function settleBadge(kind, status) {
    const labels = kind === "payout" ? payoutStatusLabels : profileStatusLabels;
    return `<span class="settle-badge settle-${String(status).toLowerCase().replace("_", "-")}">${escapeHtml(labels[status] || status)}</span>`;
}
const shortDate = new Intl.DateTimeFormat("en-IN", { dateStyle: "medium" });
function fmtDate(value) { return value ? shortDate.format(new Date(value)) : "—"; }
function totalCard(label, value, hint, accent) {
    return `<article class="settle-total${accent ? " accent" : ""}"><span>${label}</span><strong>${money.format(value)}</strong>${hint ? `<small>${hint}</small>` : ""}</article>`;
}

const earnings = { summary: null };

async function loadEarnings() {
    try {
        earnings.summary = await api("/api/organizer/earnings");
        renderEarnings();
    } catch (error) { toast(error.message, "error"); }
}

function renderEarnings() {
    const s = earnings.summary;
    if (!s) return;
    const t = s.totals;
    $("#earningsTotals").innerHTML =
        totalCard("Ready for payout", t.available, "Event over, hold passed", true)
        + totalCard("Upcoming", t.pending, `Payable ${s.holdDays} day${s.holdDays === 1 ? "" : "s"} after each event`)
        + totalCard("Being transferred", t.inPayout, "")
        + totalCard("Paid to you", t.paidOut, "");
    $("#earningsExplainer").textContent = `Ticket money is collected by Evently. You receive the ticket price minus the payment gateway fee (about 2.36%, set by Razorpay) and Evently's ${s.commissionPercent}% commission. Free events are always free. If an event is cancelled, buyers are refunded in full and the gateway fee is not returned by Razorpay.`;
    $("#earningsMenuSub").textContent = Number(t.available) > 0 ? `${money.format(t.available)} ready for payout` : "Ticket sales, fees and your bank payouts";
    renderPayoutProfile(s.profile);
    $("#earningsEvents").innerHTML = s.events.length ? `<div class="table-scroll"><table class="seats-table settle-table"><thead><tr><th>Event</th><th>Paid bookings</th><th>Ticket sales</th><th>Gateway fee</th><th>Commission</th><th>You get</th></tr></thead><tbody>${s.events.map(e => `<tr><td><strong>${escapeHtml(e.name)}</strong><small>${fmtDate(e.eventDate)}${e.status === "CANCELLED" ? " · cancelled, refunded" : (e.payableFrom && new Date(e.payableFrom) > new Date() ? ` · payable from ${fmtDate(e.payableFrom)}` : "")}</small></td><td>${e.paidBookings}</td><td>${money.format(e.gross)}</td><td>−${money.format(e.gatewayFees)}</td><td>−${money.format(e.commission)}</td><td><strong>${money.format(e.net)}</strong></td></tr>`).join("")}</tbody></table></div>`
        : `<p class="empty-hint">No paid ticket sales yet. Free events don't show here.</p>`;
    $("#earningsPayouts").innerHTML = s.payouts.length ? s.payouts.map(p => `<article class="settle-row"><div><strong>${money.format(p.amount)}</strong> ${settleBadge("payout", p.status)}<small>${escapeHtml(p.destinationMasked || "")} · ${p.entryCount} booking${p.entryCount === 1 ? "" : "s"} · created ${fmtDate(p.createdAt)}${p.paidAt ? ` · paid ${fmtDate(p.paidAt)}` : ""}${p.reference ? ` · UTR ${escapeHtml(p.reference)}` : ""}</small></div></article>`).join("")
        : `<p class="empty-hint">No payouts yet. Once an event is over and its hold has passed, we transfer what you've earned.</p>`;
}

function renderPayoutProfile(profile) {
    const form = $("#payoutProfileForm");
    $("#payoutProfileStatus").innerHTML = profile ? settleBadge("profile", profile.status) : "";
    if (!profile) {
        $("#payoutProfileView").innerHTML = "";
        form.classList.remove("hidden");
        $("#payoutProfileCancel").classList.add("hidden");
        return;
    }
    const dest = profile.method === "UPI" ? `UPI ${escapeHtml(profile.upiMasked)}` : `${escapeHtml(profile.accountHolder || "")} · ${escapeHtml(profile.ifsc)} · ${escapeHtml(profile.accountMasked)}`;
    const note = profile.status === "REJECTED" ? `<p class="rejection-note">Reviewer note: ${escapeHtml(profile.rejectionReason || "Please check your details")}</p>`
        : profile.status === "PENDING_REVIEW" ? `<p class="field-hint">We usually verify within one working day. You can sell paid tickets once verified.</p>` : "";
    $("#payoutProfileView").innerHTML = `<div class="settle-row"><div><strong>${escapeHtml(profile.legalName)}</strong><small>PAN ${escapeHtml(profile.panMasked)} · ${dest}</small></div><button type="button" class="button button-outline compact" id="payoutProfileEdit">${profile.status === "REJECTED" ? "Fix details" : "Change"}</button></div>${note}`;
    form.classList.add("hidden");
}

function setPayoutMethod(method) {
    $$("#payoutProfileForm [data-method-fields]").forEach(box => {
        const on = box.dataset.methodFields === method;
        box.classList.toggle("hidden", !on);
        $$("input", box).forEach(input => { input.required = on; });
    });
    $$("#payoutProfileForm .payout-method .segment").forEach(l => l.classList.toggle("active", $("input", l).checked));
}

document.addEventListener("click", event => {
    if (event.target.closest("#payoutProfileEdit")) {
        const p = earnings.summary?.profile;
        const form = $("#payoutProfileForm");
        form.reset();
        if (p) {
            form.legalName.value = p.legalName || "";
            form.accountHolder.value = p.accountHolder || "";
            form.ifsc.value = p.ifsc || "";
            $(`input[name=method][value=${p.method === "UPI" ? "UPI" : "BANK"}]`, form).checked = true;
        }
        setPayoutMethod(p?.method === "UPI" ? "UPI" : "BANK");
        form.classList.remove("hidden");
        $("#payoutProfileCancel").classList.remove("hidden");
        form.legalName.focus();
    }
});
$("#payoutProfileCancel").addEventListener("click", () => renderPayoutProfile(earnings.summary?.profile));
$("#payoutProfileForm").addEventListener("change", event => {
    if (event.target.name === "method") setPayoutMethod(event.target.value);
});
setPayoutMethod("BANK");
$("#payoutProfileForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    const method = $("input[name=method]:checked", form).value;
    const account = form.accountNumber.value.replace(/\s/g, "");
    if (method === "BANK" && account !== form.accountNumberConfirm.value.replace(/\s/g, "")) {
        toast("The two account numbers don't match", "error");
        return;
    }
    const body = { legalName: form.legalName.value.trim(), pan: form.pan.value.trim().toUpperCase(), method,
        accountHolder: method === "BANK" ? form.accountHolder.value.trim() : null,
        accountNumber: method === "BANK" ? account : null,
        ifsc: method === "BANK" ? form.ifsc.value.trim().toUpperCase() : null,
        upiId: method === "UPI" ? form.upiId.value.trim() : null };
    if (earnings.summary?.profile?.status === "VERIFIED"
        && !confirm("Changing payout details sends them for verification again. Until then you can't create new paid events and payouts wait. Continue?")) return;
    setBusy(form, true);
    try {
        const profile = await api("/api/organizer/payout-profile", { method: "PUT", body: JSON.stringify(body) });
        form.reset();
        if (earnings.summary) earnings.summary.profile = profile;
        renderPayoutProfile(profile);
        toast("Payout details sent for verification");
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});
$("#earningsCsv").addEventListener("click", () => downloadCsv("/api/organizer/earnings.csv", "evently-earnings.csv"));

// ---- Settlements (admin) --------------------------------------------------------------------
const settle = { tab: "verify", profiles: [], balances: [], payouts: [] };

async function loadSettlements() {
    try {
        const filter = $("#settlePayoutFilter").value;
        const [profiles, balances, payouts, pending] = await Promise.all([
            api("/api/admin/payout-profiles?status=PENDING_REVIEW"),
            api("/api/admin/settlements"),
            api(`/api/admin/payouts${filter ? `?status=${filter}` : ""}`),
            filter === "PENDING" ? null : api("/api/admin/payouts?status=PENDING")
        ]);
        Object.assign(settle, { profiles, balances, payouts });
        $("#settleVerifyCount").textContent = profiles.length;
        $("#settlePendingCount").textContent = (pending || payouts).length;
        renderSettlements();
    } catch (error) { toast(error.message, "error"); }
}

function renderSettlements() {
    $$("[data-settle-tab]").forEach(b => { const on = b.dataset.settleTab === settle.tab; b.classList.toggle("active", on); b.setAttribute("aria-selected", on); });
    $$("[data-settle-pane]").forEach(p => p.classList.toggle("hidden", p.dataset.settlePane !== settle.tab));

    $("#settleVerifyList").innerHTML = settle.profiles.length ? settle.profiles.map(r => {
        const p = r.profile;
        const dest = p.method === "UPI" ? `UPI ${escapeHtml(p.upiMasked)}` : `${escapeHtml(p.accountHolder || "")} · ${escapeHtml(p.ifsc)} · ${escapeHtml(p.accountMasked)}`;
        return `<article class="settle-row"><div><strong>${escapeHtml(r.hostName || r.name)}</strong><small>${escapeHtml(r.email)} · legal name ${escapeHtml(p.legalName)} · PAN ${escapeHtml(p.panMasked)}</small><small>${dest} · submitted ${fmtDate(p.submittedAt)}</small></div><div class="admin-event-actions"><button class="button button-primary compact" data-verify-profile="${r.userId}">Verify</button><button class="button button-danger compact" data-reject-profile="${r.userId}">Reject</button></div></article>`;
    }).join("") : `<p class="empty-hint">No payout details waiting for verification.</p>`;

    $("#settleBalances").innerHTML = settle.balances.length ? `<div class="table-scroll"><table class="seats-table settle-table"><thead><tr><th>Organizer</th><th>Ready</th><th>Upcoming</th><th>In payout</th><th>Paid</th><th>Commission</th><th></th></tr></thead><tbody>${settle.balances.map(b => `<tr><td><strong>${escapeHtml(b.hostName || b.name)}</strong><small>${escapeHtml(b.email)} · ${b.profileStatus ? escapeHtml(profileStatusLabels[b.profileStatus] || b.profileStatus) : "no payout details"}</small></td><td><strong>${money.format(b.available)}</strong></td><td>${money.format(b.pending)}</td><td>${money.format(b.inPayout)}</td><td>${money.format(b.paidOut)}</td><td><button class="text-button" data-commission="${b.organizerId}" data-current="${b.commissionPercent}" data-custom="${b.customCommission}">${b.commissionPercent}%${b.customCommission ? " (custom)" : ""}</button></td><td>${Number(b.available) > 0 && b.profileStatus === "VERIFIED" ? `<button class="button button-primary compact" data-create-payout="${b.organizerId}" data-amount="${b.available}">Pay out</button>` : ""}</td></tr>`).join("")}</tbody></table></div>`
        : `<p class="empty-hint">No organizer has paid ticket sales yet.</p>`;

    $("#settlePayouts").innerHTML = settle.payouts.length ? settle.payouts.map(p => `<article class="settle-row"><div><strong>${money.format(p.amount)}</strong> ${settleBadge("payout", p.status)}<small>#${p.id} · ${escapeHtml(p.destinationMasked || "")} · ${p.entryCount} booking${p.entryCount === 1 ? "" : "s"} · created ${fmtDate(p.createdAt)}${p.paidAt ? ` · paid ${fmtDate(p.paidAt)}` : ""}${p.reference ? ` · UTR ${escapeHtml(p.reference)}` : ""}</small><div class="payout-detail" id="payoutDetail${p.id}"></div></div><div class="admin-event-actions">${p.status === "PENDING" ? `<button class="button button-outline compact" data-payout-detail="${p.id}">Bank details</button><button class="button button-primary compact" data-payout-paid="${p.id}">Mark paid</button><button class="button button-danger compact" data-payout-cancel="${p.id}">Cancel</button>` : ""}<button class="button button-outline compact" data-payout-csv="${p.id}">CSV</button></div></article>`).join("")
        : `<p class="empty-hint">Nothing here.</p>`;
}

async function settleAction(promise, message) {
    try { await promise; toast(message); await loadSettlements(); } catch (error) { toast(error.message, "error"); }
}

document.addEventListener("click", async event => {
    const t = event.target;
    const tab = t.closest("[data-settle-tab]");
    if (tab) { settle.tab = tab.dataset.settleTab; renderSettlements(); return; }
    const verify = t.closest("[data-verify-profile]");
    if (verify && confirm("Mark these payout details as verified? Check the PAN name matches the bank account holder first.")) {
        return settleAction(api(`/api/admin/payout-profiles/${verify.dataset.verifyProfile}/verify`, { method: "POST" }), "Organizer verified");
    }
    const reject = t.closest("[data-reject-profile]");
    if (reject) {
        const reason = prompt("What should the organizer fix? They will see this note.");
        if (reason && reason.trim()) return settleAction(api(`/api/admin/payout-profiles/${reject.dataset.rejectProfile}/reject`, { method: "POST", body: JSON.stringify({ reason: reason.trim() }) }), "Sent back to the organizer");
        return;
    }
    const create = t.closest("[data-create-payout]");
    if (create && confirm(`Create a payout of ${money.format(create.dataset.amount)}? You then transfer it from the bank and mark it paid with the UTR.`)) {
        settle.tab = "payouts";
        $("#settlePayoutFilter").value = "PENDING";
        return settleAction(api(`/api/admin/settlements/${create.dataset.createPayout}/payouts`, { method: "POST", body: JSON.stringify({}) }), "Payout created");
    }
    const commission = t.closest("[data-commission]");
    if (commission) {
        const answer = prompt("Commission for this organizer, in % (0 to 50). Leave empty to use the default. Applies to new sales only.", commission.dataset.custom === "true" ? commission.dataset.current : "");
        if (answer === null) return;
        const percent = answer.trim() === "" ? null : Number(answer);
        if (percent !== null && (!Number.isFinite(percent) || percent < 0 || percent > 50)) return toast("Enter a number from 0 to 50", "error");
        return settleAction(api(`/api/admin/organizers/${commission.dataset.commission}/commission`, { method: "PUT", body: JSON.stringify({ percent }) }), "Commission updated");
    }
    const detail = t.closest("[data-payout-detail]");
    if (detail) {
        try {
            const d = await api(`/api/admin/payouts/${detail.dataset.payoutDetail}`);
            const dest = d.destination;
            $(`#payoutDetail${detail.dataset.payoutDetail}`).innerHTML = dest ? `<dl class="payout-dest"><dt>Name</dt><dd>${escapeHtml(dest.legalName)}</dd>${dest.method === "UPI" ? `<dt>UPI</dt><dd>${escapeHtml(dest.upiId)}</dd>` : `<dt>Holder</dt><dd>${escapeHtml(dest.accountHolder)}</dd><dt>Account</dt><dd>${escapeHtml(dest.accountNumber)}</dd><dt>IFSC</dt><dd>${escapeHtml(dest.ifsc)}</dd>`}<dt>Organizer</dt><dd>${escapeHtml(d.organizerName)} · ${escapeHtml(d.organizerEmail)}</dd></dl>` : "";
        } catch (error) { toast(error.message, "error"); }
        return;
    }
    const paid = t.closest("[data-payout-paid]");
    if (paid) {
        const reference = prompt("Bank reference (UTR) of the transfer:");
        if (reference && reference.trim()) return settleAction(api(`/api/admin/payouts/${paid.dataset.payoutPaid}/paid`, { method: "POST", body: JSON.stringify({ reference: reference.trim() }) }), "Payout marked as paid");
        return;
    }
    const cancel = t.closest("[data-payout-cancel]");
    if (cancel && confirm("Cancel this payout? Its bookings go back to the organizer's balance. Only do this if no money was sent.")) {
        return settleAction(api(`/api/admin/payouts/${cancel.dataset.payoutCancel}/cancel`, { method: "POST" }), "Payout cancelled");
    }
    const csv = t.closest("[data-payout-csv]");
    if (csv) downloadCsv(`/api/admin/payouts/${csv.dataset.payoutCsv}/entries.csv`, `payout-${csv.dataset.payoutCsv}.csv`);
});
$("#settlePayoutFilter").addEventListener("change", loadSettlements);

// ---- Poster upload --------------------------------------------------------------------------
// Phones produce 3-10 MB photos. Shrinking in the browser keeps uploads fast on mobile data and
// gives WhatsApp a preview image it will actually show (it skips very large ones).
const POSTER_MAX_WIDTH = 1600;

function showPosterPreview(url) {
    const form = $("#eventForm");
    form.elements.imageUrl.value = url;
    $("#posterPreview").classList.toggle("hidden", !url);
    $("#posterPreviewImg").src = url || "";
    if (!url) $("#posterFile").value = "";
}

function shrinkImage(file) {
    return new Promise((resolve, reject) => {
        const img = new Image();
        const objectUrl = URL.createObjectURL(file);
        img.onload = () => {
            const scale = Math.min(1, POSTER_MAX_WIDTH / img.naturalWidth);
            const canvas = document.createElement("canvas");
            canvas.width = Math.round(img.naturalWidth * scale);
            canvas.height = Math.round(img.naturalHeight * scale);
            const ctx = canvas.getContext("2d");
            ctx.fillStyle = "#fff";                       // transparent PNGs get a white background in JPEG
            ctx.fillRect(0, 0, canvas.width, canvas.height);
            ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
            URL.revokeObjectURL(objectUrl);
            canvas.toBlob(blob => blob ? resolve(blob) : reject(new Error("Could not process the image")), "image/jpeg", 0.82);
        };
        img.onerror = () => { URL.revokeObjectURL(objectUrl); reject(new Error("That file isn't an image we can read")); };
        img.src = objectUrl;
    });
}

$("#posterFile").addEventListener("change", async event => {
    const file = event.target.files[0];
    if (!file) return;
    const submit = $("#eventSubmit");
    const hint = $("#posterHint");
    submit.disabled = true;
    hint.textContent = "Uploading poster...";
    try {
        const blob = await shrinkImage(file);
        const body = new FormData();
        body.append("file", blob, "poster.jpg");
        // Not api(): it would force a JSON content type onto the multipart upload.
        const response = await fetch("/api/organizer/images", {
            method: "POST", headers: { Authorization: `Bearer ${state.token}` }, body
        });
        const result = await response.json().catch(() => null);
        if (!response.ok) throw new Error(result?.message || `Upload failed (${response.status})`);
        showPosterPreview(result.url);
        hint.textContent = "Poster uploaded.";
    } catch (error) {
        toast(error.message, "error");
        event.target.value = "";
        hint.textContent = "Shown on the event page and in WhatsApp previews. A wide (landscape) image works best.";
    } finally {
        submit.disabled = false;
    }
});
$("#posterRemove").addEventListener("click", () => showPosterPreview(""));
// The poster field is filled only by an upload (outside image links are not accepted).

// Phones: city/date/price filters stay folded away until asked for, so events show up first.
$("#filterToggle").addEventListener("click", () => openModal("filtersModal"));
$("#applyFilters").addEventListener("click", closeModals);

function updateFilterCount() {
    const count = [$("#dateFilter").value, $("#minPriceFilter").value, $("#maxPriceFilter").value,
        $("#availabilityFilter").value !== "0" ? "1" : ""].filter(Boolean).length;
    $("#filterCount").textContent = count;
    $("#filterCount").classList.toggle("hidden", count === 0);
    $("#filterToggle").classList.toggle("active", count > 0);
}
["#dateFilter", "#minPriceFilter", "#maxPriceFilter", "#availabilityFilter"].forEach(id =>
    $(id).addEventListener("input", updateFilterCount));

$("#quickChips").addEventListener("click", event => {
    const chip = event.target.closest("[data-quick]");
    if (!chip) return;
    const key = chip.dataset.quick;
    const on = !quickFilters.has(key);
    on ? quickFilters.add(key) : quickFilters.delete(key);
    // "Today" and "This weekend" can't both be true; picking one clears the other.
    const other = { today: "weekend", weekend: "today" }[key];
    if (on && other) quickFilters.delete(other);
    $$("#quickChips [data-quick]").forEach(c => {
        const active = quickFilters.has(c.dataset.quick);
        c.classList.toggle("active", active);
        c.setAttribute("aria-pressed", String(active));
    });
    renderEvents();
});

$("#hostBandButton").addEventListener("click", () => {
    if (!state.user) return openModal("registerModal");
    location.hash = ["ADMIN", "ORGANIZER"].includes(state.user.role) ? "#admin" : "#profile";
});

// ---- Passwordless sign-in ("Continue with email") ----------------------------------------------
const emailCode = { eventId: null, email: null, name: null, phone: null, cooldownTimer: null };

function openEmailCode({ eventId = null } = {}) {
    closeModals();
    emailCode.eventId = eventId;
    const rsvp = eventId !== null;
    const event = rsvp ? findEvent(eventId) : null;
    const modal = $("#emailCodeModal");
    modal.classList.toggle("rsvp-mode", rsvp);
    modal.querySelectorAll(".rsvp-only input").forEach(input => { input.required = rsvp; });
    $("#emailCodeEyebrow").textContent = rsvp ? "Reserve your place" : "Quick sign-in";
    $("#emailCodeTitle").textContent = rsvp && event ? event.name : "Continue with email";
    $("#emailCodeIntro").textContent = rsvp
        ? "Tell us who's coming. We'll email you a code to confirm it's you. No password needed."
        : "We'll email you a 6-digit code. No password needed.";
    $("#emailCodeStartForm").classList.remove("hidden");
    $("#emailCodeVerifyForm").classList.add("hidden");
    $("#emailCodeVerifyForm").reset();
    openModal("emailCodeModal");
}

function startResendCooldown() {
    const button = $("#emailCodeResend");
    let left = 60;
    clearInterval(emailCode.cooldownTimer);
    button.disabled = true;
    button.textContent = `Resend code (${left}s)`;
    emailCode.cooldownTimer = setInterval(() => {
        left -= 1;
        if (left <= 0) {
            clearInterval(emailCode.cooldownTimer);
            button.disabled = false;
            button.textContent = "Resend code";
        } else {
            button.textContent = `Resend code (${left}s)`;
        }
    }, 1000);
}

async function sendEmailCode() {
    await api("/api/auth/email-code", {
        method: "POST", auth: false,
        body: JSON.stringify({ email: emailCode.email, name: emailCode.name, phone: emailCode.phone })
    });
    startResendCooldown();
}

$("#emailCodeStartForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget; setBusy(form, true);
    const data = Object.fromEntries(new FormData(form));
    emailCode.email = data.email.trim().toLowerCase();
    emailCode.name = (data.name || "").trim() || null;
    emailCode.phone = (data.phone || "").trim() || null;
    try {
        await sendEmailCode();
        $("#emailCodeSentTo").textContent = emailCode.email;
        form.classList.add("hidden");
        $("#emailCodeVerifyForm").classList.remove("hidden");
        $("#emailCodeVerifyForm").elements.code.focus();
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

$("#emailCodeVerifyForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget; setBusy(form, true);
    try {
        const result = await api("/api/auth/email-code/verify", {
            method: "POST", auth: false,
            body: JSON.stringify({ email: emailCode.email, code: form.elements.code.value.trim() })
        });
        const eventId = emailCode.eventId;
        applySession(result);
        // They came here to RSVP: carry straight on to choosing seats.
        if (eventId !== null) beginBooking(eventId);
    } catch (error) {
        toast(error.message, "error");
        form.elements.code.select();
    } finally { setBusy(form, false); }
});

$("#emailCodeResend").addEventListener("click", async () => {
    try { await sendEmailCode(); toast("A new code is on its way"); }
    catch (error) { toast(error.message, "error"); }
});
$("#emailCodeBack").addEventListener("click", () => {
    $("#emailCodeVerifyForm").classList.add("hidden");
    $("#emailCodeStartForm").classList.remove("hidden");
});
document.addEventListener("click", event => {
    if (event.target.closest("[data-email-code]")) openEmailCode();
});

// ---- Registration questions --------------------------------------------------------------------
const QUESTION_TYPES = [
    ["SHORT_TEXT", "Short answer"], ["LONG_TEXT", "Paragraph"],
    ["SELECT", "Dropdown (pick one)"], ["CHECKBOXES", "Checkboxes (pick any)"]
];
const MAX_QUESTIONS = 10;

function questionRow(question = {}) {
    const type = question.type || "SHORT_TEXT";
    const row = document.createElement("div");
    row.className = "question-row";
    if (question.id) row.dataset.id = question.id;
    row.innerHTML = `
        <div class="question-main">
            <input class="q-label" maxlength="200" placeholder="Question, e.g. Which college are you from?" value="${escapeHtml(question.label || "")}">
            <select class="q-type">${QUESTION_TYPES.map(([value, label]) => `<option value="${value}" ${value === type ? "selected" : ""}>${label}</option>`).join("")}</select>
        </div>
        <textarea class="q-options" rows="3" placeholder="One option per line">${escapeHtml((question.options || []).join("\n"))}</textarea>
        <div class="question-foot">
            <label class="q-required"><input type="checkbox" ${question.required ? "checked" : ""}> Required</label>
            <button type="button" class="text-button q-remove">Remove</button>
        </div>`;
    const syncOptions = () => row.querySelector(".q-options").classList.toggle("hidden", !["SELECT", "CHECKBOXES"].includes(row.querySelector(".q-type").value));
    row.querySelector(".q-type").addEventListener("change", syncOptions);
    row.querySelector(".q-remove").addEventListener("click", () => { row.remove(); syncAddQuestion(); });
    syncOptions();
    return row;
}

function syncAddQuestion() {
    $("#addQuestion").disabled = $("#questionList").children.length >= MAX_QUESTIONS;
}

function renderQuestionBuilder(questions) {
    const list = $("#questionList");
    list.innerHTML = "";
    questions.forEach(question => list.appendChild(questionRow(question)));
    syncAddQuestion();
}

function collectQuestions() {
    return Array.from($("#questionList").children)
        .map(row => {
            const type = row.querySelector(".q-type").value;
            return {
                id: row.dataset.id || null,
                label: row.querySelector(".q-label").value.trim(),
                type,
                options: ["SELECT", "CHECKBOXES"].includes(type)
                    ? row.querySelector(".q-options").value.split("\n").map(o => o.trim()).filter(Boolean) : [],
                required: row.querySelector(".q-required input").checked
            };
        })
        .filter(question => question.label);
}

// ---- Organizer: sub-events of a fest ---------------------------------------------------------
const MAX_SUB_EVENTS = 20;

function subEventRow(sub = {}) {
    const row = document.createElement("div");
    row.className = "question-row sub-event-row";
    if (sub.id) row.dataset.id = sub.id;
    const booked = sub.id ? sub.totalSeats - sub.availableSeats : 0;
    row.innerHTML = `
        <input class="se-name" maxlength="120" placeholder="Name, e.g. Paper presentation" value="${escapeHtml(sub.name || "")}" aria-label="Sub-event name">
        <div class="form-row se-numbers">
            <label>Price (₹)<input class="se-price" type="number" min="0" step="0.01" value="${sub.price ?? 0}"></label>
            <label>Seats<input class="se-seats" type="number" min="${Math.max(1, booked)}" max="10000" value="${sub.totalSeats ?? 50}"></label>
            <label>Starts <span class="optional">(optional)</span><input class="se-start" type="datetime-local" value="${sub.startsAt ? sub.startsAt.slice(0, 16) : ""}"></label>
        </div>
        <input class="se-description" maxlength="500" placeholder="One line about it (optional)" value="${escapeHtml(sub.description || "")}" aria-label="Sub-event description">
        <div class="question-foot">
            <small class="field-hint">${booked ? `${booked} registered, so it can't be removed` : ""}</small>
            <button type="button" class="text-button q-remove" ${booked ? "disabled" : ""}>Remove</button>
        </div>`;
    row.querySelector(".q-remove").addEventListener("click", () => { row.remove(); syncAddSubEvent(); syncApprovalAvailability(); });
    row.querySelector(".se-price").addEventListener("input", syncApprovalAvailability);
    return row;
}

function syncAddSubEvent() {
    $("#addSubEvent").disabled = $("#subEventList").children.length >= MAX_SUB_EVENTS;
}

function renderSubEventBuilder(subs) {
    const list = $("#subEventList");
    list.innerHTML = "";
    subs.forEach(sub => list.appendChild(subEventRow(sub)));
    syncAddSubEvent();
}

function collectSubEvents() {
    return Array.from($("#subEventList").children)
        .map(row => ({
            id: row.dataset.id ? Number(row.dataset.id) : null,
            name: row.querySelector(".se-name").value.trim(),
            description: row.querySelector(".se-description").value.trim() || null,
            price: Number(row.querySelector(".se-price").value || 0),
            totalSeats: Number(row.querySelector(".se-seats").value || 0),
            startsAt: row.querySelector(".se-start").value || null
        }))
        .filter(sub => sub.name);
}

$("#addSubEvent").addEventListener("click", () => {
    if ($("#subEventList").children.length >= MAX_SUB_EVENTS) return;
    const row = subEventRow();
    $("#subEventList").appendChild(row);
    row.querySelector(".se-name").focus();
    syncAddSubEvent();
});

$("#addQuestion").addEventListener("click", () => {
    if ($("#questionList").children.length >= MAX_QUESTIONS) return;
    const row = questionRow();
    $("#questionList").appendChild(row);
    row.querySelector(".q-label").focus();
    syncAddQuestion();
});

function renderBookingQuestions(questions) {
    $("#bookingQuestions").innerHTML = questions.map(q => {
        const name = `q_${escapeHtml(q.id)}`;
        // One wrapper, so the label text and its * stay on one line inside the grid label.
        const label = `<span>${escapeHtml(q.label)}${q.required ? ' <span class="required-mark">*</span>' : ""}</span>`;
        const req = q.required ? "required" : "";
        if (q.type === "LONG_TEXT") return `<label>${label}<textarea name="${name}" maxlength="2000" rows="3" ${req}></textarea></label>`;
        if (q.type === "SELECT") return `<label>${label}<select name="${name}" ${req}><option value="">Choose...</option>${q.options.map(o => `<option>${escapeHtml(o)}</option>`).join("")}</select></label>`;
        if (q.type === "CHECKBOXES") return `<fieldset class="booking-checkboxes" data-question="${escapeHtml(q.id)}" data-required="${q.required}"><legend>${label}</legend>${q.options.map(o => `<label class="check-option"><input type="checkbox" name="${name}" value="${escapeHtml(o)}"> ${escapeHtml(o)}</label>`).join("")}</fieldset>`;
        return `<label>${label}<input name="${name}" maxlength="300" ${req}></label>`;
    }).join("");
}

/** Answers keyed by question id; throws (with a readable message) if a required checkbox group is empty. */
function collectBookingAnswers(form) {
    const questions = JSON.parse(form.dataset.questions || "[]");
    const answers = {};
    for (const q of questions) {
        const field = `q_${q.id}`;
        if (q.type === "CHECKBOXES") {
            const picked = Array.from(form.querySelectorAll(`input[name="${CSS.escape(field)}"]:checked`)).map(box => box.value);
            if (q.required && !picked.length) throw new Error(`Please answer "${q.label}"`);
            if (picked.length) answers[q.id] = picked;
        } else {
            const value = (form.elements[field]?.value || "").trim();
            if (value) answers[q.id] = value;
        }
    }
    return answers;
}

// ---- Approval mode: event form switch -----------------------------------------------------------
function syncApprovalAvailability() {
    const form = $("#eventForm");
    const paid = Number(form.elements.ticketPrice.value) > 0
        || Array.from($$("#subEventList .se-price")).some(input => Number(input.value) > 0);
    form.elements.requiresApproval.disabled = paid;
    if (paid) form.elements.requiresApproval.checked = false;
    $("#requiresApprovalHint").textContent = paid
        ? "Reviewing registrations is available for free events for now."
        : "For shortlisting: people apply, you approve or decline, and approved people get their ticket. Free events only.";
}
$("#eventForm").elements.ticketPrice.addEventListener("input", syncApprovalAvailability);

// ---- Organizer: registrations (approve / decline) ----------------------------------------------
const reg = { eventId: null, overview: null, tab: "APPLIED" };

async function openRegistrations(eventId) {
    reg.eventId = Number(eventId);
    reg.tab = "APPLIED";
    openModal("registrationsModal");
    await loadRegistrations();
}

async function loadRegistrations() {
    if (!reg.eventId) return;
    try {
        reg.overview = await api(`/api/organizer/events/${reg.eventId}/registrations`);
        renderRegistrations();
    } catch (error) { toast(error.message, "error"); }
}

function renderRegistrations() {
    const o = reg.overview;
    $("#regEventName").textContent = o.eventName;
    $("#regSummary").textContent = `${o.availableSeats} seat${o.availableSeats === 1 ? "" : "s"} left` +
        (o.requiresApproval ? " · new registrations wait for your approval" : " · registrations are confirmed automatically");
    $("#regCountApplied").textContent = o.waiting;
    $("#regCountConfirmed").textContent = o.approved;
    $("#regCountDeclined").textContent = o.declined;
    document.querySelectorAll("[data-reg-tab]").forEach(tab => tab.classList.toggle("active", tab.dataset.regTab === reg.tab));
    const waitingTab = reg.tab === "APPLIED";
    $("#regBulk").classList.toggle("hidden", !waitingTab || !o.waiting);
    $("#regSelectAll").checked = false;
    const questions = Object.fromEntries(o.questions.map(q => [q.id, q.label]));
    const rows = o.registrations.filter(r => r.status === reg.tab);
    $("#regList").innerHTML = rows.length ? rows.map(r => {
        const answers = Object.entries(r.answers || {})
            .filter(([id]) => questions[id])
            .map(([id, value]) => `<div><span>${escapeHtml(/[?:.]$/.test(questions[id]) ? questions[id] : questions[id] + ":")}</span> ${escapeHtml(Array.isArray(value) ? value.join(", ") : value)}</div>`).join("");
        return `<article class="reg-row">
            ${waitingTab ? `<input type="checkbox" class="reg-pick" value="${escapeHtml(r.bookingRef)}" aria-label="Select ${escapeHtml(r.name)}">` : ""}
            <div class="reg-body">
                <strong>${escapeHtml(r.name)}</strong> <small>${r.seats} seat${r.seats === 1 ? "" : "s"}</small>
                ${r.subEvents ? `<p class="reg-subevents">${escapeHtml(r.subEvents)}</p>` : ""}
                <p>${escapeHtml(r.email)}${r.phone ? ` · <a href="tel:${escapeHtml(r.phone)}">${escapeHtml(r.phone)}</a>` : ""} · ${dateTime.format(new Date(r.registeredAt))}</p>
                ${answers ? `<div class="reg-answers">${answers}</div>` : ""}
            </div>
        </article>`;
    }).join("") : `<p class="empty-hint">${waitingTab ? "Nobody is waiting for a decision." : "Nobody here yet."}</p>`;
    syncRegButtons();
}

function pickedRefs() {
    return Array.from(document.querySelectorAll(".reg-pick:checked")).map(box => box.value);
}
function syncRegButtons() {
    const n = pickedRefs().length;
    $("#regApprove").disabled = $("#regDecline").disabled = n === 0;
    $("#regApprove").textContent = n ? `Approve ${n}` : "Approve";
    $("#regDecline").textContent = n ? `Decline ${n}` : "Decline";
}

async function decideRegistrations(decision) {
    const refs = pickedRefs();
    if (!refs.length) return;
    if (decision === "DECLINE" && !confirm(`Decline ${refs.length} registration${refs.length === 1 ? "" : "s"}? They'll get an email saying they weren't selected.`)) return;
    const buttons = [$("#regApprove"), $("#regDecline")];
    buttons.forEach(b => { b.disabled = true; });
    try {
        const result = await api(`/api/organizer/events/${reg.eventId}/registrations/decisions`, {
            method: "POST", body: JSON.stringify({ decision, bookingRefs: refs })
        });
        const done = decision === "APPROVE" ? `${result.approved} approved` : `${result.declined} declined`;
        const skipped = result.skipped.length ? `. ${result.skipped.length} skipped: ${[...new Set(result.skipped.map(s => s.reason))].join("; ")}` : "";
        toast(done + skipped, result.skipped.length ? "error" : "success");
        await Promise.all([loadRegistrations(), loadManagedEvents()]);
    } catch (error) {
        toast(error.message, "error");
        syncRegButtons();
    }
}

document.addEventListener("click", event => {
    const open = event.target.closest("[data-registrations-event]");
    const tab = event.target.closest("[data-reg-tab]");
    if (open) openRegistrations(open.dataset.registrationsEvent);
    if (tab && reg.overview) { reg.tab = tab.dataset.regTab; renderRegistrations(); }
});
document.addEventListener("change", event => {
    if (event.target.classList.contains("reg-pick")) syncRegButtons();
});
$("#regSelectAll").addEventListener("change", event => {
    document.querySelectorAll(".reg-pick").forEach(box => { box.checked = event.target.checked; });
    syncRegButtons();
});
$("#regApprove").addEventListener("click", () => decideRegistrations("APPROVE"));
$("#regDecline").addEventListener("click", () => decideRegistrations("DECLINE"));

// ---- Volunteer door links ------------------------------------------------------------------------
function doorUrl(token) { return `${location.origin}/door#${token}`; }

async function loadDoorLinks() {
    if (!scanner.eventId) return;
    try {
        const links = await api(`/api/organizer/events/${scanner.eventId}/door-links`);
        $("#doorLinkList").innerHTML = links.length ? links.map(l => `<div class="door-link-row ${l.active ? "" : "is-off"}">
            <div><strong>${escapeHtml(l.label)}</strong><small>${l.active ? "Active" : "Turned off"} · created ${dateTime.format(new Date(l.createdAt))}</small></div>
            ${l.active ? `<button type="button" class="text-button" data-revoke-door="${l.id}">Turn off</button>` : ""}
        </div>`).join("") : "";
    } catch (error) { toast(error.message, "error"); }
}

$("#doorLinkForm").addEventListener("submit", async event => {
    event.preventDefault(); const form = event.currentTarget; setBusy(form, true);
    try {
        const created = await api(`/api/organizer/events/${scanner.eventId}/door-links`, {
            method: "POST", body: JSON.stringify({ label: form.elements.label.value.trim() })
        });
        const url = doorUrl(created.token);
        const share = `Door scanner for ${$("#checkInEventName").textContent} (${created.label}): ${url}`;
        const box = $("#doorLinkCreated");
        box.innerHTML = `<p><strong>Send this link now.</strong> For safety it won't be shown again; you can always create another.</p>
            <input readonly value="${escapeHtml(url)}" aria-label="Volunteer link">
            <div class="door-link-actions">
                <button type="button" class="button button-primary compact" id="doorLinkCopy">Copy link</button>
                <a class="button button-outline compact" target="_blank" rel="noopener" href="https://wa.me/?text=${encodeURIComponent(share)}">Send on WhatsApp</a>
            </div>`;
        box.classList.remove("hidden");
        $("#doorLinkCopy").addEventListener("click", async () => {
            try { await navigator.clipboard.writeText(url); toast("Link copied"); }
            catch { box.querySelector("input").select(); toast("Select the link and copy it", "error"); }
        });
        form.reset();
        loadDoorLinks();
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); }
});

document.addEventListener("click", async event => {
    const revoke = event.target.closest("[data-revoke-door]");
    if (!revoke || !confirm("Turn off this link? The volunteer using it won't be able to scan any more.")) return;
    try {
        await api(`/api/organizer/events/${scanner.eventId}/door-links/${revoke.dataset.revokeDoor}`, { method: "DELETE" });
        toast("Link turned off");
        loadDoorLinks();
    } catch (error) { toast(error.message, "error"); }
});

// A volunteer opened /door#<secret>: show only the scanner for that event, no sign-in.
async function refreshVolunteerCount() {
    try {
        const session = await api("/api/door/session", { auth: false, headers: { "X-Door-Token": scanner.doorToken } });
        $("#checkInCount").textContent = `${session.checkedInSeats} / ${session.seats}`;
        return session;
    } catch (error) {
        showVolunteerError(error.message);
        return null;
    }
}

function showVolunteerError(message) {
    stopScanner();
    $("#checkInModal").classList.add("volunteer-dead");
    if (!scanner.eventId) $("#checkInEventName").textContent = "Door scanner";
    showCheckInResult({ outcome: "INVALID", message });
}

async function startVolunteerDoor() {
    const token = decodeURIComponent(location.hash.slice(1));
    const modal = $("#checkInModal");
    modal.classList.add("volunteer-mode");
    openModal("checkInModal");
    if (!token) return showVolunteerError("This door link is incomplete. Open the full link the organizer sent you.");
    scanner.doorToken = token;
    const session = await refreshVolunteerCount();
    if (!session) return;
    scanner.eventId = session.eventId;
    $("#checkInEventName").textContent = session.eventName;
    $("#checkInVolunteerNote").textContent = `${session.label} · ${session.venue} · ${dateTime.format(new Date(session.eventDate))}`;
    startScanner();
}

if (location.pathname === "/door") startVolunteerDoor();


// ---- Account hub, city picker, sounds ----------------------------------------------------------
document.addEventListener("pointerdown", event => {
    const target = event.target.closest("button, .button, .chip, .segment, .city-option");
    if (target && !target.disabled) sound.play("tap");
}, { passive: true });

$$("[data-booking-tab]").forEach(tab => tab.addEventListener("click", () => {
    state.bookingTab = tab.dataset.bookingTab;
    renderBookings();
}));

$("#cityButton").addEventListener("click", openCityPicker);
$("#settingsCityButton").addEventListener("click", openCityPicker);
$("#detectCity").addEventListener("click", detectCity);
$("#citySearch").addEventListener("input", renderCityList);
$("#cityList").addEventListener("click", event => {
    const option = event.target.closest("[data-city]");
    if (option) chooseCity(option.dataset.city);
});
fillCityOptions();

const soundSetting = $("#soundSetting");
const tapSoundSetting = $("#tapSoundSetting");
soundSetting.checked = sound.settings.moments;
tapSoundSetting.checked = sound.settings.taps;
$("#darkSetting").checked = document.documentElement.getAttribute("data-theme") === "dark";
soundSetting.addEventListener("change", () => {
    sound.set("moments", soundSetting.checked);
    sound.play("success");   // a preview, so people know what they turned on
});
tapSoundSetting.addEventListener("change", () => {
    sound.set("taps", tapSoundSetting.checked);
    sound.play("tap");
});
$("#darkSetting").addEventListener("change", event => applyTheme(event.currentTarget.checked ? "dark" : "light"));

$("#inviteOrganizerBtn").addEventListener("click", async () => {
    const url = location.origin + "/";
    const text = "Run your next event on Evently: registrations without Google Forms, approve who gets in, "
        + "and QR tickets scanned at the door. Free for free events.";
    if (navigator.share) {
        try { await navigator.share({ title: "Evently for organizers", text, url }); return; }
        catch (error) { if (error.name === "AbortError") return; }
    }
    window.open(`https://wa.me/?text=${encodeURIComponent(`${text} ${url}`)}`, "_blank", "noopener");
});

$("#accountLogout").addEventListener("click", () => {
    logout();
    location.hash = "#home";
});

$("#deleteAccountBtn").addEventListener("click", () => {
    $("#deleteAccountForm").reset();
    $("#deleteAccountForm button[type='submit']").disabled = true;
    openModal("deleteAccountModal");
});
$("#deleteAccountForm").elements.confirmation.addEventListener("input", event => {
    $("#deleteAccountForm button[type='submit']").disabled = event.currentTarget.value.trim().toUpperCase() !== "DELETE";
});
$("#deleteAccountForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    if (form.elements.confirmation.value.trim().toUpperCase() !== "DELETE") return;
    setBusy(form, true);
    try {
        await api("/api/users/me/delete", { method: "POST", body: JSON.stringify({ confirmation: "DELETE" }) });
        closeModals();
        logout(false);
        location.hash = "#home";
        sound.play("cancel");
        toast("Your account has been deleted");
    } catch (error) { toast(error.message, "error"); }
    finally { setBusy(form, false); form.querySelector("button[type='submit']").disabled = true; }
});

// ---- Screens ----------------------------------------------------------------------------------
// One screen at a time, like a native app. The #hash names the screen, so the browser's back
// button, refresh and shared links all work. "#events" is the home screen scrolled to the list.
window.addEventListener("hashchange", () => route({ navigated: true }));
$("#avatarButton").addEventListener("click", () => { location.hash = "#profile"; });
route();

// Event cards are focusable: Enter opens them like a tap.
document.addEventListener("keydown", event => {
    if (event.key !== "Enter") return;
    const card = event.target.closest?.(".event-card[data-view]");
    if (card && event.target === card) openEventDetails(card.dataset.view);
});

$("#newEventButton").addEventListener("click", () => {
    resetEventForm();
    openEventForm();
    $("#eventForm").scrollIntoView({ behavior: "smooth", block: "start" });
    $("#eventForm").elements.name.focus({ preventScroll: true });
});

