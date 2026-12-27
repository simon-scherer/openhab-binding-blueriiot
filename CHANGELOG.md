# Changelog

## 0.3.0

- Conductivity, salinity, salt, TDS and the test strip values have units now (`Number:ElectricConductivity`, `Number:Density`, `Number:Dimensionless`).
- Existing things are updated automatically.
  Plain `Number` items keep working and receive the same numbers.

## 0.2.1

- Restarting or disabling the account bridge no longer leaves a wrong status such as "Interrupted".
- Polling continues after unexpected errors and after a rejected request.
  It only stops if the login itself is rejected.
- The fetch interval is no longer restarted each time the bridge comes online.

## 0.2.0

- First version for openHAB 5.3 (Jetty 12).

## 0.1.1

- Last version for openHAB 5.0 to 5.2.
