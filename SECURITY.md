# Security Policy

## Supported project status

Pocket Dev Studio is an actively developed project. It is not represented as a production-hardened service or application. Please do not use it to process sensitive production data without an independent security review.

## Reporting a vulnerability

Please do not publish exploitable vulnerability details, credentials, personal data, or proof-of-concept payloads in a public issue.

Use GitHub's private vulnerability reporting feature for this repository if it is enabled. Otherwise, contact the repository maintainer through the private contact method available on the GitHub profile and include:

- A concise description of the affected component.
- The impact and conditions required to reproduce the issue.
- A minimal proof of concept, with secrets and personal data removed.
- Any suggested mitigation, if known.

Do not test against systems or data you do not own or have explicit permission to assess.

## Scope and priorities

Examples of security-relevant reports include:

- Authentication or authorization bypass.
- Cross-account or cross-organization data exposure.
- Credential leakage or insecure secret handling.
- Unsafe file operations or path validation failures.
- Injection, arbitrary code execution, or unintended command execution.
- Unsafe handling of untrusted AI-provider output.

## Coordinated disclosure

Please allow the maintainer reasonable time to investigate and prepare a fix before public disclosure. Do not assume a report is resolved until a fix or mitigation has been published and verified.

## Safe handling

Never commit API keys, access tokens, private keys, database passwords, production data, or unredacted logs. Rotate any credential that may have been exposed.
