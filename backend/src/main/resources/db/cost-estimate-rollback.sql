-- Explicit operator action: removes only estimates from this assumption version.
-- Never deletes orders, inventory movements, sale-time snapshots or assumed prices.
DELETE FROM order_cost_estimates WHERE assumption_version='DO_AN_ASSUMPTIONS_V1';
