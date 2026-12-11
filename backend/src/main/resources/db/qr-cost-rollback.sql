-- Roll back only estimates created by QR_RECORDED_V1; details cascade.
DELETE FROM order_cost_estimates WHERE assumption_version='QR_RECORDED_V1';
