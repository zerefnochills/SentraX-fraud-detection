document.addEventListener('DOMContentLoaded', function () {
    var customerSelect = document.getElementById('customerId');
    var hintBox = document.getElementById('customerBaselineHint');
    var fillNormalBtn = document.getElementById('fillNormalBtn');
    var fillAnomalyBtn = document.getElementById('fillAnomalyBtn');

    function selectedBaseline() {
        if (!customerSelect || customerSelect.selectedIndex < 0) {
            return null;
        }
        var opt = customerSelect.options[customerSelect.selectedIndex];
        return {
            location: opt.getAttribute('data-location') || 'Noida',
            device: opt.getAttribute('data-device') || 'DEV-1001'
        };
    }

    function updateBaselineHint() {
        var baseline = selectedBaseline();
        if (!hintBox || !baseline) {
            return;
        }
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

    var liveBtn = document.getElementById('liveRefreshBtn');
    var pollHandle = null;

    function fetchMetrics(url) {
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
            })
            .catch(function () { /* keep current values on transient network error */ });
    }

    if (liveBtn) {
        liveBtn.addEventListener('click', function () {
            var metricsUrl = liveBtn.getAttribute('data-metrics-url');
            if (!metricsUrl) return;
            if (pollHandle === null) {
                fetchMetrics(metricsUrl);
                pollHandle = window.setInterval(function () { fetchMetrics(metricsUrl); }, 10000);
                liveBtn.textContent = 'Live Refresh: On';
                liveBtn.classList.remove('btn-secondary');
            } else {
                window.clearInterval(pollHandle);
                pollHandle = null;
                liveBtn.textContent = 'Live Refresh: Off';
                liveBtn.classList.add('btn-secondary');
            }
        });
    }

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
});
