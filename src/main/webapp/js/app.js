document.addEventListener('DOMContentLoaded', function () {
    var topbar = document.getElementById('appTopbar');
    var contextPath = topbar ? (topbar.getAttribute('data-context-path') || '') : '';
    var csrfToken = topbar ? (topbar.getAttribute('data-csrf') || '') : '';

    // 1. Theme persistence (Dark SOC default)
    var themeBtn = document.getElementById('themeToggleBtn');
    function applyTheme(theme) {
        if (theme === 'light') {
            document.documentElement.setAttribute('data-theme', 'light');
            if (themeBtn) themeBtn.textContent = 'Dark SOC';
        } else {
            document.documentElement.removeAttribute('data-theme');
            if (themeBtn) themeBtn.textContent = 'Light Mode';
        }
    }
    var savedTheme = window.localStorage ? window.localStorage.getItem('sentrax.theme') : null;
    applyTheme(savedTheme === 'light' ? 'light' : 'dark');

    function toggleTheme() {
        var current = document.documentElement.getAttribute('data-theme') === 'light' ? 'light' : 'dark';
        var next = current === 'light' ? 'dark' : 'light';
        if (window.localStorage) {
            window.localStorage.setItem('sentrax.theme', next);
        }
        applyTheme(next);
    }
    if (themeBtn) {
        themeBtn.addEventListener('click', toggleTheme);
    }

    // 2. Toast helper
    function showToast(message, variant) {
        var container = document.getElementById('toastContainer');
        if (!container) return;
        var toast = document.createElement('div');
        toast.className = 'toast' + (variant ? (' toast-' + variant) : '');
        toast.textContent = message;
        container.appendChild(toast);
        window.setTimeout(function () {
            if (toast.parentNode) toast.parentNode.removeChild(toast);
        }, 4200);
    }

    // 3. Animate SVG risk score gauges (semi-circular arc length ~ 251.2)
    var gauges = document.querySelectorAll('.risk-gauge');
    for (var g = 0; g < gauges.length; g++) {
        var gauge = gauges[g];
        var scoreVal = parseFloat(gauge.getAttribute('data-score') || '0');
        var clamped = Math.max(0, Math.min(100, isNaN(scoreVal) ? 0 : scoreVal));
        var arc = gauge.querySelector('.gauge-arc');
        if (arc) {
            var arcLen = 251.3;
            arc.setAttribute('stroke-dasharray', String(arcLen));
            arc.setAttribute('stroke-dashoffset', String(arcLen * (1 - clamped / 100)));
        }
    }

    // 4. New Transaction quick-fill baseline & anomaly simulator
    var customerSelect = document.getElementById('customerId');
    var hintBox = document.getElementById('customerBaselineHint');
    var fillNormalBtn = document.getElementById('fillNormalBtn');
    var fillAnomalyBtn = document.getElementById('fillAnomalyBtn');

    function selectedBaseline() {
        if (!customerSelect || customerSelect.selectedIndex < 0) return null;
        var opt = customerSelect.options[customerSelect.selectedIndex];
        return {
            location: opt.getAttribute('data-location') || 'Noida',
            device: opt.getAttribute('data-device') || 'DEV-1001'
        };
    }

    function updateBaselineHint() {
        var baseline = selectedBaseline();
        if (!hintBox || !baseline) return;
        hintBox.textContent = 'Baseline: home location ' + baseline.location + ' · registered device ' + baseline.device;
    }

    if (customerSelect) {
        customerSelect.addEventListener('change', updateBaselineHint);
        updateBaselineHint();
    }
    if (fillNormalBtn) {
        fillNormalBtn.addEventListener('click', function () {
            var baseline = selectedBaseline();
            if (!baseline) return;
            document.getElementById('amount').value = '480.00';
            document.getElementById('currency').value = 'INR';
            document.getElementById('merchant').value = 'Local Supermart';
            document.getElementById('location').value = baseline.location;
            document.getElementById('deviceId').value = baseline.device;
        });
    }
    if (fillAnomalyBtn) {
        fillAnomalyBtn.addEventListener('click', function () {
            document.getElementById('amount').value = '225000.00';
            document.getElementById('currency').value = 'INR';
            document.getElementById('merchant').value = 'Offshore Electronics';
            document.getElementById('location').value = 'Zurich';
            document.getElementById('deviceId').value = 'DEV-UNTRUSTED-99';
        });
    }

    // 5. 7-Day Trend SVG Chart + Live KPI polling
    var trendSvg = document.getElementById('trendChartSvg');
    function renderTrendSvg(dailyTrend) {
        if (!trendSvg || !Array.isArray(dailyTrend) || dailyTrend.length === 0) return;
        while (trendSvg.firstChild) trendSvg.removeChild(trendSvg.firstChild);

        var svgNs = 'http://www.w3.org/2000/svg';
        var maxTotal = 1;
        for (var i = 0; i < dailyTrend.length; i++) {
            if (dailyTrend[i].total > maxTotal) maxTotal = dailyTrend[i].total;
        }
        var colWidth = 420 / dailyTrend.length;
        var barW = Math.min(34, colWidth * 0.56);

        for (var j = 0; j < dailyTrend.length; j++) {
            var d = dailyTrend[j];
            var x = j * colWidth + (colWidth - barW) / 2;
            var chartHeight = 92;
            var yBottom = 100;

            var segments = [
                { count: d.safe, cls: 'trend-bar-safe' },
                { count: d.suspicious, cls: 'trend-bar-suspicious' },
                { count: d.fraud, cls: 'trend-bar-fraud' }
            ];
            for (var s = 0; s < segments.length; s++) {
                if (segments[s].count <= 0) continue;
                var h = Math.max(3, (segments[s].count / maxTotal) * chartHeight);
                yBottom -= h;
                var rect = document.createElementNS(svgNs, 'rect');
                rect.setAttribute('x', String(x));
                rect.setAttribute('y', String(yBottom));
                rect.setAttribute('width', String(barW));
                rect.setAttribute('height', String(h));
                rect.setAttribute('rx', '3');
                rect.setAttribute('class', segments[s].cls);
                trendSvg.appendChild(rect);
            }

            var label = document.createElementNS(svgNs, 'text');
            label.setAttribute('x', String(j * colWidth + colWidth / 2));
            label.setAttribute('y', '115');
            label.setAttribute('class', 'trend-label');
            label.textContent = String(d.date).slice(5);
            trendSvg.appendChild(label);
        }
    }

    var liveBtn = document.getElementById('liveRefreshBtn');
    var pollHandle = null;
    var lastOpenAlerts = null;

    function fetchMetrics(url, notifyOnIncrease) {
        fetch(url, { credentials: 'same-origin' })
            .then(function (resp) { return resp.ok ? resp.json() : null; })
            .then(function (data) {
                if (!data) return;
                var safeEl = document.getElementById('kpiSafe');
                var suspEl = document.getElementById('kpiSuspicious');
                var fraudEl = document.getElementById('kpiFraud');
                var alertEl = document.getElementById('kpiOpenAlerts');
                if (safeEl) safeEl.textContent = data.safeCount;
                if (suspEl) suspEl.textContent = data.suspiciousCount;
                if (fraudEl) fraudEl.textContent = data.fraudCount;
                if (alertEl) alertEl.textContent = data.openAlertCount;
                if (notifyOnIncrease && lastOpenAlerts !== null && data.openAlertCount > lastOpenAlerts) {
                    showToast('New fraud alert raised (' + data.openAlertCount + ' open)', 'fraud');
                }
                lastOpenAlerts = data.openAlertCount;
                if (data.dailyTrend) renderTrendSvg(data.dailyTrend);
            })
            .catch(function () { /* ignore transient polling error */ });
    }

    if (trendSvg) {
        var initialMetricsUrl = trendSvg.getAttribute('data-metrics-url');
        if (initialMetricsUrl) fetchMetrics(initialMetricsUrl, false);
    }

    if (liveBtn) {
        liveBtn.addEventListener('click', function () {
            var metricsUrl = liveBtn.getAttribute('data-metrics-url');
            if (!metricsUrl) return;
            if (pollHandle === null) {
                fetchMetrics(metricsUrl, true);
                pollHandle = window.setInterval(function () { fetchMetrics(metricsUrl, true); }, 10000);
                liveBtn.textContent = 'Live Refresh: On';
                liveBtn.classList.remove('btn-secondary');
                showToast('Live SOC polling enabled (10s interval)', 'safe');
            } else {
                window.clearInterval(pollHandle);
                pollHandle = null;
                liveBtn.textContent = 'Live Refresh: Off';
                liveBtn.classList.add('btn-secondary');
                showToast('Live SOC polling paused');
            }
        });
    }

    // 6. Alerts bulk select + Batch Import sample
    var selectAllAlerts = document.getElementById('selectAllAlerts');
    if (selectAllAlerts) {
        selectAllAlerts.addEventListener('change', function () {
            var boxes = document.querySelectorAll('.alert-checkbox');
            for (var i = 0; i < boxes.length; i++) {
                boxes[i].checked = selectAllAlerts.checked;
            }
        });
    }

    var loadSampleBatchBtn = document.getElementById('loadSampleBatchBtn');
    var csvPayload = document.getElementById('csvPayload');
    if (loadSampleBatchBtn && csvPayload) {
        loadSampleBatchBtn.addEventListener('click', function () {
            csvPayload.value = [
                'customerId,amount,currency,merchant,location,deviceId',
                '1,480.00,INR,Big Bazaar,Noida,DEV-1001',
                '2,950.00,INR,Zomato,Delhi,DEV-1002',
                '1,240000.00,INR,Offshore Crypto,Zurich,DEV-ROGUE-1'
            ].join('\n');
        });
    }

    // 7. Slide-over Quick-Inspector Drawer on Dashboard
    var drawer = document.getElementById('caseDrawer');
    var drawerBackdrop = document.getElementById('caseDrawerBackdrop');
    var drawerBody = document.getElementById('caseDrawerBody');
    var drawerTitle = document.getElementById('caseDrawerTitle');
    var closeDrawerBtn = document.getElementById('closeDrawerBtn');

    function closeDrawer() {
        if (drawer) drawer.classList.remove('open');
        if (drawerBackdrop) drawerBackdrop.classList.remove('open');
    }

    if (closeDrawerBtn) closeDrawerBtn.addEventListener('click', closeDrawer);
    if (drawerBackdrop) drawerBackdrop.addEventListener('click', closeDrawer);

    function renderDrawerContent(data) {
        if (!drawerBody || !data || !data.transaction) return;
        var t = data.transaction;
        var c = data.customer;
        var alerts = data.alerts || [];

        if (drawerTitle) drawerTitle.textContent = 'Case #' + t.id;
        while (drawerBody.firstChild) drawerBody.removeChild(drawerBody.firstChild);

        var summary = document.createElement('div');
        summary.className = 'kv-grid';
        var pairs = [
            ['Amount', t.amount + ' ' + t.currency],
            ['Risk', t.riskLevel + ' (' + t.riskScore + ')'],
            ['Status', t.status],
            ['Customer', c ? (c.fullName + ' [' + c.riskTier + ']') : ('#' + t.customerId)],
            ['Merchant', t.merchant || '-'],
            ['Location / Device', (t.location || '-') + ' · ' + (t.deviceId || '-')]
        ];
        for (var i = 0; i < pairs.length; i++) {
            var item = document.createElement('div');
            item.className = 'kv-item';
            var lbl = document.createElement('span');
            lbl.className = 'kv-label';
            lbl.textContent = pairs[i][0];
            var val = document.createElement('span');
            val.className = 'kv-value';
            val.textContent = pairs[i][1];
            item.appendChild(lbl);
            item.appendChild(val);
            summary.appendChild(item);
        }
        drawerBody.appendChild(summary);

        var alertsHeading = document.createElement('h4');
        alertsHeading.textContent = 'Linked Alerts (' + alerts.length + ')';
        drawerBody.appendChild(alertsHeading);

        if (alerts.length === 0) {
            var emptyP = document.createElement('p');
            emptyP.className = 'hint';
            emptyP.textContent = 'No alerts raised for this transaction.';
            drawerBody.appendChild(emptyP);
        } else {
            var ul = document.createElement('ul');
            ul.className = 'alert-list';
            for (var a = 0; a < alerts.length; a++) {
                var li = document.createElement('li');
                var strong = document.createElement('strong');
                strong.textContent = alerts[a].ruleName + (alerts[a].resolved ? ' [Resolved]' : ' [Open]');
                var br = document.createElement('br');
                var span = document.createElement('span');
                span.textContent = alerts[a].message;
                li.appendChild(strong);
                li.appendChild(br);
                li.appendChild(span);
                ul.appendChild(li);
            }
            drawerBody.appendChild(ul);
        }

        var noteLabel = document.createElement('label');
        noteLabel.textContent = 'Quick Disposition Note';
        var noteInput = document.createElement('textarea');
        noteInput.rows = 2;
        noteInput.value = t.resolutionNote || '';
        drawerBody.appendChild(noteLabel);
        drawerBody.appendChild(noteInput);

        var actions = document.createElement('div');
        actions.className = 'action-row';

        function submitQuickDisposition(disposition) {
            var body = new URLSearchParams();
            body.set('transactionId', String(t.id));
            body.set('disposition', disposition);
            body.set('resolutionNote', noteInput.value || '');

            fetch(contextPath + '/api/transactions/detail', {
                method: 'POST',
                credentials: 'same-origin',
                headers: {
                    'Content-Type': 'application/x-www-form-urlencoded',
                    'X-CSRF-Token': csrfToken
                },
                body: body.toString()
            })
                .then(function (resp) { return resp.ok ? resp.json() : null; })
                .then(function (updated) {
                    if (!updated) {
                        showToast('Failed to update case #' + t.id, 'fraud');
                        return;
                    }
                    var statusBadge = document.getElementById('txnStatusBadge-' + t.id);
                    if (statusBadge) {
                        statusBadge.textContent = updated.status;
                        statusBadge.className = 'badge badge-' + updated.status.toLowerCase();
                    }
                    var alertEl = document.getElementById('kpiOpenAlerts');
                    if (alertEl && typeof updated.openAlertCount === 'number') {
                        alertEl.textContent = updated.openAlertCount;
                    }
                    showToast('Case #' + t.id + ' marked ' + updated.status,
                            updated.status === 'CLEARED' ? 'safe' : 'fraud');
                    closeDrawer();
                    if (trendSvg) {
                        var mUrl = trendSvg.getAttribute('data-metrics-url');
                        if (mUrl) fetchMetrics(mUrl, false);
                    }
                })
                .catch(function () { showToast('Network error updating case', 'fraud'); });
        }

        var clearBtn = document.createElement('button');
        clearBtn.type = 'button';
        clearBtn.className = 'btn-inline btn-safe';
        clearBtn.textContent = 'Clear Legitimate';
        clearBtn.addEventListener('click', function () { submitQuickDisposition('CLEARED'); });

        var fraudBtn = document.createElement('button');
        fraudBtn.type = 'button';
        fraudBtn.className = 'btn-inline btn-danger';
        fraudBtn.textContent = 'Confirm Fraud';
        fraudBtn.addEventListener('click', function () { submitQuickDisposition('CONFIRMED_FRAUD'); });

        var fullLink = document.createElement('a');
        fullLink.className = 'link-btn';
        fullLink.href = contextPath + '/transactions/detail?id=' + t.id;
        fullLink.textContent = 'Open full case →';

        actions.appendChild(clearBtn);
        actions.appendChild(fraudBtn);
        actions.appendChild(fullLink);
        drawerBody.appendChild(actions);
    }

    var inspectBtns = document.querySelectorAll('.quick-inspect-btn');
    for (var b = 0; b < inspectBtns.length; b++) {
        inspectBtns[b].addEventListener('click', function () {
            var txnId = this.getAttribute('data-txn-id');
            if (!txnId || !drawer) return;
            drawer.classList.add('open');
            if (drawerBackdrop) drawerBackdrop.classList.add('open');
            if (drawerTitle) drawerTitle.textContent = 'Loading #' + txnId + '...';
            if (drawerBody) drawerBody.textContent = 'Fetching case telemetry...';

            fetch(contextPath + '/api/transactions/detail?id=' + encodeURIComponent(txnId), {
                credentials: 'same-origin'
            })
                .then(function (resp) { return resp.ok ? resp.json() : null; })
                .then(function (data) {
                    if (!data) {
                        if (drawerBody) drawerBody.textContent = 'Unable to load transaction details.';
                        return;
                    }
                    renderDrawerContent(data);
                })
                .catch(function () {
                    if (drawerBody) drawerBody.textContent = 'Error loading transaction details.';
                });
        });
    }

    // 8. Global keyboard shortcuts (/ search, N new txn, A alerts, T theme, Esc close drawer)
    document.addEventListener('keydown', function (e) {
        var tag = e.target && e.target.tagName ? e.target.tagName.toUpperCase() : '';
        if (e.key === 'Escape') {
            closeDrawer();
            return;
        }
        if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || e.ctrlKey || e.metaKey || e.altKey) {
            return;
        }
        if (e.key === '/') {
            var searchInput = document.getElementById('dashboardSearchInput');
            if (searchInput) {
                e.preventDefault();
                searchInput.focus();
            }
        } else if (e.key === 'n' || e.key === 'N') {
            window.location.href = contextPath + '/transaction/new';
        } else if (e.key === 'a' || e.key === 'A') {
            window.location.href = contextPath + '/alerts';
        } else if (e.key === 't' || e.key === 'T') {
            toggleTheme();
        }
    });
});
