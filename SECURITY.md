# Security

## Reporting a problem

Report it through GitHub private vulnerability reporting: open the repository's **Security** tab, choose **Report a vulnerability**, and describe the problem. Please do not open a public issue for a vulnerability.

## What must never be committed

- Secrets of any kind (passwords, tokens, keys). `.env` files hold non-secrets only and are gitignored.
- Third-party vendor jars or data. Dependencies come from Maven Central through Gradle.
