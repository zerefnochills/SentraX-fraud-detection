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
});
