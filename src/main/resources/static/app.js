'use strict';

const $ = id => document.getElementById(id);
const TOPUP_CENTS = 500;
const CREDITS_PER_CENT = 10;
const TYPES = { TOPUP: 'Top-up', CHARGE: 'Charge', CAPTURE: 'Job captured', ADJUSTMENT: 'Adjustment' };

// Kept for this tab only, so that returning from Stripe does not need a second sign-in.
let auth = sessionStorage.getItem('auth');
let wallet = new URLSearchParams(location.search).get('wallet');
let entries = new Map();
let olderFrom = null;
let topupKey = null;
let timer;

async function api(path, body, key) {
  const headers = { Authorization: auth };
  if (body) headers['Content-Type'] = 'application/json';
  if (key) headers['Idempotency-Key'] = key;
  const response = await fetch('/api/v1' + path, {
    method: body ? 'POST' : 'GET', headers, body: body && JSON.stringify(body),
    credentials: 'omit', // otherwise a wrong password opens the browser's own login box
  });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw Object.assign(new Error(data.detail || 'The request failed.'), { status: response.status, data });
  return data;
}

function say(text, isError = false) {
  if ($('message').textContent !== text) $('message').textContent = text;
  $('message').classList.toggle('error', isError);
}

function show(signedIn) {
  $('signin').hidden = signedIn;
  $('wallet').hidden = $('signout').hidden = !signedIn;
}

function signOut(text = '', isError = false) {
  clearTimeout(timer);
  sessionStorage.removeItem('auth');
  auth = null;
  entries.clear();
  show(false);
  say(text, isError);
}

function start() {
  entries.clear();
  olderFrom = null;
  show(true);
  refresh();
}

function add(page) {
  page.items.forEach(item => entries.set(item.id, item));
}

function render(animate) {
  const known = new Set([...$('rows').children].map(row => row.dataset.id));
  const rows = [...entries.values()].sort((a, b) => b.id - a.id).map(item => {
    const row = document.createElement('tr');
    row.dataset.id = item.id;
    if (animate && !known.has(row.dataset.id)) row.className = 'new';
    const cells = [new Date(item.createdAt).toLocaleString(), TYPES[item.type] || item.type,
      (item.amount > 0 ? '+' : '\u2212') + Math.abs(item.amount).toLocaleString(), item.balanceAfter.toLocaleString()];
    cells.forEach((text, i) => {
      const cell = row.insertCell();
      cell.textContent = text;
      if (i > 1) cell.className = 'num';
      if (i === 2) cell.classList.add(item.amount > 0 ? 'in' : 'out');
    });
    return row;
  });
  $('rows').replaceChildren(...rows);
  $('history').hidden = rows.length === 0;
  $('empty').hidden = rows.length > 0;
  $('older').hidden = olderFrom === null;
}

async function refresh() {
  clearTimeout(timer);
  const current = wallet;
  try {
    if (!document.hidden) {
      const [state, page] = await Promise.all([api('/wallets/' + current), api(`/wallets/${current}/transactions?limit=20`)]);
      if (!auth || wallet !== current) return;
      $('balance').textContent = state.available.toLocaleString();
      const dollars = (state.available / CREDITS_PER_CENT / 100).toLocaleString('en-US', { style: 'currency', currency: 'USD' });
      $('detail').textContent = `credits available, worth ${dollars}`
        + (state.reserved ? `. ${state.reserved.toLocaleString()} more are reserved for running jobs` : '');
      const changed = page.items.some(item => !entries.has(item.id));
      const first = entries.size === 0;
      // Start again if so much is new that rows between this page and the old ones would be missing.
      if (first || page.items.every(item => !entries.has(item.id))) {
        entries.clear();
        olderFrom = page.nextBefore;
      }
      add(page);
      if (changed || first) render(!first);
      if ($('message').dataset.offline) {
        delete $('message').dataset.offline;
        say('');
      }
    }
  } catch (error) {
    if (error.status === 401) return signOut('The account or password is wrong.', true);
    if (error.status === 404 || error.status === 400) return signOut('That wallet does not exist.', true);
    $('message').dataset.offline = 'yes';
    say('Cannot reach the server. Trying again.', true);
  }
  timer = setTimeout(refresh, 2000);
}

$('signin').addEventListener('submit', async event => {
  event.preventDefault();
  const bytes = new TextEncoder().encode($('user').value + ':' + $('password').value);
  auth = 'Basic ' + btoa(String.fromCharCode(...bytes));
  try {
    wallet = await api('/wallets', { customerId: $('customer').value }).then(created => created.id, error => {
      if (error.data?.walletId) return error.data.walletId; // this customer already has a wallet
      throw error;
    });
    sessionStorage.setItem('auth', auth);
    $('password').value = '';
    history.replaceState(null, '', '?wallet=' + wallet);
    say('');
    start();
  } catch (error) {
    signOut(error.status === 401 ? 'The account or password is wrong.' : error.message, true);
  }
});

$('topup').addEventListener('click', async () => {
  $('topup').disabled = true;
  // The same key is used until the server gives a clear answer, so a retry cannot add credits twice.
  topupKey ??= crypto.randomUUID();
  try {
    const checkout = await api(`/wallets/${wallet}/checkouts`, { amountCents: TOPUP_CENTS }, topupKey);
    topupKey = null;
    say('Opening Stripe test checkout.');
    location.assign(checkout.url);
    return;
  } catch (error) {
    if (error.data?.type !== 'urn:usage-wallet:stripe-disabled') return finishTopup(error);
  }
  try {
    const credits = TOPUP_CENTS * CREDITS_PER_CENT;
    await api(`/wallets/${wallet}/topups`, { amount: credits }, topupKey);
    say(`Added ${credits.toLocaleString()} test credits. Stripe is not configured, so no payment was made.`);
    finishTopup();
    refresh();
  } catch (error) {
    finishTopup(error);
  }
});

function finishTopup(error) {
  $('topup').disabled = false;
  if (!error || (error.status && error.status < 500)) topupKey = null;
  if (error) {
    say(error.status === 403 ? 'Without Stripe, only the admin account can add test credits.' : error.message, true);
  }
}

$('older').addEventListener('click', async () => {
  const page = await api(`/wallets/${wallet}/transactions?limit=20&before=${olderFrom}`).catch(error => say(error.message, true));
  if (!page) return;
  add(page);
  olderFrom = page.nextBefore;
  render(false);
});

$('signout').addEventListener('click', () => signOut());
// The browser may restore this page from memory after going back from Stripe.
addEventListener('pageshow', () => { $('topup').disabled = false; });

const outcome = new URLSearchParams(location.search).get('checkout');
if (outcome) {
  say(outcome === 'success' ? 'Payment sent. Credits appear as soon as Stripe confirms it.' : 'Payment cancelled.');
  history.replaceState(null, '', '?wallet=' + wallet);
}
if (auth && wallet) start();
