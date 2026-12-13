# Security

Redline runs entirely on your phone. It has no server and no accounts, and it only sends data off the phone when you configure Live upload to your own server.

## Reporting a vulnerability

If you find a security problem (for example, a way for another app to read your logs, or for a malicious adapter or DBC/CSV file to crash the app or run code), please report it privately through GitHub's [private vulnerability reporting](https://github.com/lionblaze55/redline/security/advisories/new) rather than in a public issue.

Include what you found, how to reproduce it, and which version you tested. You'll get a reply as soon as possible, and credit in the release notes if you'd like it.

## Supported versions

Only the latest release gets fixes.

## Vehicle safety

Redline reads diagnostic data and can clear trouble codes. It doesn't write ECU settings, run actuator tests or reprogram modules. If you find a way it could affect how a vehicle drives, treat that as a security report.
