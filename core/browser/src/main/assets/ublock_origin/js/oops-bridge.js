/*
 * Copyright (C) 2026 Oops Project
 *
 * Added to Oops's modified copy of uBlock Origin 1.76.2 (2026-12) to bridge
 * GeckoView native messaging policy updates into uBlock Origin.
 *
 * This file is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free
 * Software Foundation, version 3 of the License (GPL-3.0-only).
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See LICENSE.txt or
 * <https://www.gnu.org/licenses/gpl-3.0.html> for details.
 */
/* global browser */

import µb from './background.js';

const NATIVE_PORT_NAME = 'oopsUblockBridge';
const MAX_RECONNECT_ATTEMPTS = 10;
const RECONNECT_DELAY_MS = 250;

let activePort = null;
let latestPolicy = null;
let reconnectAttempts = 0;
let reconnectTimer = null;
let badgeHookInstalled = false;
const lastReportedByTab = new Map();

function reportBlockedCountForTab(tabId) {
    if (activePort === null || typeof tabId !== 'number') {
        return;
    }
    const pageStore = typeof µb.pageStoreFromTabId === 'function'
        ? µb.pageStoreFromTabId(tabId)
        : null;
    if (!pageStore) {
        return;
    }
    const rawUrl = pageStore.rawURL || (pageStore.tabContext && pageStore.tabContext.normalURL) || '';
    if (!rawUrl || (!rawUrl.startsWith('http://') && !rawUrl.startsWith('https://'))) {
        return;
    }
    const count = pageStore.isNotTrusted()
        ? ((pageStore.counts && pageStore.counts.blocked && pageStore.counts.blocked.any) || 0)
        : 0;
    const prev = lastReportedByTab.get(tabId);
    if (prev && prev.url === rawUrl && prev.count === count) {
        return;
    }
    lastReportedByTab.set(tabId, { url: rawUrl, count });
    try {
        activePort.postMessage({
            type: 'blockedCount',
            url: rawUrl,
            count,
        });
    } catch (_) {
        // Port disconnected; reconnect handler will recover.
    }
}

function installBadgeHook() {
    if (badgeHookInstalled || typeof µb.updateToolbarIcon !== 'function') {
        return;
    }
    badgeHookInstalled = true;
    const originalUpdateToolbarIcon = µb.updateToolbarIcon.bind(µb);
    µb.updateToolbarIcon = function(tabId, newParts) {
        originalUpdateToolbarIcon(tabId, newParts);
        reportBlockedCountForTab(tabId);
    };
}

function normalizeHosts(hosts) {
    if (!Array.isArray(hosts)) {
        return [];
    }
    const result = [];
    const seen = new Set();
    for (const entry of hosts) {
        if (typeof entry !== 'string') {
            continue;
        }
        const host = entry.trim().toLowerCase();
        if (host.length > 0 && !seen.has(host)) {
            seen.add(host);
            result.push(host);
        }
    }
    return result;
}

function escapeRegExp(value) {
    return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

function buildTrustedSiteLines(policy) {
    const baseDirectives = Array.isArray(µb.defaultTrustedSiteDirectives)
        ? µb.defaultTrustedSiteDirectives
        : ['chrome-extension-scheme', 'moz-extension-scheme'];
    const lines = [...baseDirectives];
    if (policy.globalEnabled !== false) {
        for (const host of normalizeHosts(policy.allowlistedHosts)) {
            lines.push(host);
        }
        return lines;
    }
    const enabledHosts = normalizeHosts(policy.enabledOverrideHosts);
    if (enabledHosts.length === 0) {
        lines.push('/^https?:\\/\\//');
    } else {
        const hostPattern = enabledHosts.map(escapeRegExp).join('|');
        lines.push(`/^https?:\\/\\/(?!(?:[^/]+\\.)?(?:${hostPattern})(?::\\d+)?(?:\\/|\\?|#|$))/`);
    }
    return lines;
}

async function applyPolicy(policy) {
    try {
        await µb.isReadyPromise;
    } catch (_) {
        // Proceed with trustedSites update even if optional startup step threw.
    }
    const lines = buildTrustedSiteLines(policy);
    µb.trustedSites.fromLines(lines);
    if (typeof µb.saveWhitelist === 'function') {
        µb.saveWhitelist();
    }
    installBadgeHook();
}

function scheduleReconnect() {
    if (reconnectTimer !== null || reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
        return;
    }
    reconnectAttempts += 1;
    reconnectTimer = setTimeout(() => {
        reconnectTimer = null;
        connectBridge();
    }, RECONNECT_DELAY_MS);
}

function connectBridge() {
    if (activePort !== null) {
        return;
    }
    let port;
    try {
        port = browser.runtime.connectNative(NATIVE_PORT_NAME);
    } catch (_) {
        scheduleReconnect();
        return;
    }
    activePort = port;
    port.onMessage.addListener(message => {
        if (!message || typeof message !== 'object') {
            return;
        }
        reconnectAttempts = 0;
        latestPolicy = message;
        void applyPolicy(message);
    });
    port.onDisconnect.addListener(() => {
        if (activePort === port) {
            activePort = null;
        }
        if (latestPolicy === null) {
            scheduleReconnect();
        }
    });
}

connectBridge();
