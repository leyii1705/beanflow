# BeanFlow project instructions

BeanFlow is a Spring Boot application serving the frontend on port 8080. The canonical runtime JAR is selected by `runtime/main-jar.txt`.

## Run

When asked to run the project, first check port 8080. If occupied, verify the running process is BeanFlow using the JAR selected in `runtime/main-jar.txt` and the `beanflow` database; leave it running. If the port is occupied by another process or verification is inconclusive, report that and do not stop it or start another backend. If the port is free, from the project root run `& ".\start-beanflow-jar.cmd"` in PowerShell. Preserve quoting for paths containing spaces and parentheses. The script loads the selected JAR, PostgreSQL configuration, Mailpit and OTP settings. Check startup and HTTP availability. Do not use `run.cmd --production` for ordinary runs.

Run does not mean build or restart. Do not build unless requested, restart unless requested, or change the running JAR or database on your own. Never print passwords or secrets. If credentials are missing, ask the user to configure them securely.

## Build, restart and deploy

Build only when requested. Restart only when requested. Before deployment, test, back up and verify the target and current state; verify the deployment afterwards. Do not change the database or selected JAR without authorization.
