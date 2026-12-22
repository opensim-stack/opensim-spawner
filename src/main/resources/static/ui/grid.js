import { fetchWithTimeout, showToast, withWorkingOverlay } from '/ui/ui-helpers.js';

const enableHypergrid = document.getElementById('enable-hypergrid');
const help = document.getElementById('hypergrid-help');
const statusBadge = document.getElementById('hypergrid-status');
const publicUrl = document.getElementById('hypergrid-public-url');
const publicPort = document.getElementById('hypergrid-public-port');
const hostname = document.getElementById('hypergrid-hostname');
const simulator = document.getElementById('hypergrid-simulator');
const toastContainer = document.getElementById('toast-container');

const loadStatus = async () => {
  const response = await fetchWithTimeout('/ui/api/grid/hypergrid');
  if (!response.ok) {
    throw new Error((await response.text()) || `Could not load Hypergrid status (${response.status}).`);
  }
  return response.json();
};

const applyStatus = (state) => {
  const available = !!state?.available;
  const enabled = !!state?.enabled;
  const partiallyEnabled = !!state?.partiallyEnabled;

  if (enableHypergrid) {
    enableHypergrid.checked = enabled;
    enableHypergrid.disabled = !available || enabled;
  }
  if (help) {
    help.textContent = !available
      ? 'Configure at least one simulator before Hypergrid can be enabled.'
      : enabled
        ? 'Hypergrid is enabled. Disabling it is not currently supported.'
        : partiallyEnabled
          ? 'Configuration is partially enabled. Enable Hypergrid to validate and complete it.'
          : 'Enabling Hypergrid updates all simulator configuration and restarts every simulator container. This operation cannot currently be reversed from the UI.';
  }
  if (statusBadge) {
    const label = !available ? 'Unavailable' : enabled ? 'Hypergrid enabled' : partiallyEnabled ? 'Partially enabled' : 'Hypergrid disabled';
    const tone = !available || partiallyEnabled
      ? 'text-amber-200 border-amber-400/40 bg-amber-500/15'
      : enabled
        ? 'text-emerald-200 border-emerald-400/40 bg-emerald-500/15'
        : 'text-gray-200 border-gray-500/40 bg-gray-500/10';
    statusBadge.className = `inline-flex items-center rounded-full border px-3 py-1 text-xs font-medium ${tone}`;
    statusBadge.textContent = label;
  }

  if (publicUrl) publicUrl.textContent = String(state?.publicURL || '—');
  if (publicPort) publicPort.textContent = state?.publicPort == null ? '—' : String(state.publicPort);
  if (hostname) hostname.textContent = String(state?.baseHostName || '—');
  if (simulator) {
    const name = String(state?.simulator || '');
    const level = String(state?.level || '');
    simulator.textContent = name ? `${name}${level ? ` (${level})` : ''}` : '—';
  }
};

const enable = async () => {
  const response = await fetchWithTimeout('/ui/api/grid/hypergrid', {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ enabled: 'true' }).toString()
  });
  if (!response.ok) {
    throw new Error((await response.text()) || `Could not enable Hypergrid (${response.status}).`);
  }
  return response.json();
};

document.addEventListener('DOMContentLoaded', () => {
  withWorkingOverlay(async () => applyStatus(await loadStatus()), 'Loading grid configuration ...')
    .catch((error) => showToast(toastContainer, error instanceof Error ? error.message : 'Failed to load grid configuration.', 'error'));

  enableHypergrid?.addEventListener('change', async () => {
    if (!enableHypergrid.checked) {
      return;
    }
    if (!window.confirm('Enable Hypergrid and restart all simulator containers? This cannot currently be reversed from the UI.')) {
      enableHypergrid.checked = false;
      return;
    }

    enableHypergrid.disabled = true;
    try {
      const state = await withWorkingOverlay(enable, 'Enabling Hypergrid and restarting simulators ...');
      applyStatus(state);
      showToast(toastContainer, 'Hypergrid enabled.', 'success');
    } catch (error) {
      enableHypergrid.checked = false;
      enableHypergrid.disabled = false;
      showToast(toastContainer, error instanceof Error ? error.message : 'Failed to enable Hypergrid.', 'error');
    }
  });
});
