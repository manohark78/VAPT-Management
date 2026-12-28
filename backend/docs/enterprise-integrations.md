# Optional enterprise integrations

Both integrations default to disabled. Leave them disabled on the laptop. Supply secrets at deployment through the server secret store. Never commit them to Git.

## Certificate sign-in

Set VAPT_SSO_CERTIFICATE_ENABLED=true only on an HTTPS connector that validates enterprise client certificates with a dedicated company trust store. Configure SERVER_SSL_CLIENT_AUTH=want to allow local login or need to require a client certificate for every connection. Configure server certificate, key store and trust store through Spring Boot SSL settings. The connector must provide the verified client certificate chain to the servlet. Identity headers are ignored.

The leaf certificate must be valid with a single distinct email SAN matching an active, unlocked local account. Its role and scopes come from the application. Pending users require activation. This mode supports company client certificates. It does not implement an Entra browser redirect or SAML.

## Outlook delivery

Use VAPT_MAIL_ENABLED=true only in an authorized environment. Configure VAPT_MAIL_TENANT, VAPT_MAIL_CLIENT, VAPT_MAIL_SECRET, VAPT_MAIL_SENDER and VAPT_MAIL_BASE_URL (the application's HTTPS origin). Use an app registration with Microsoft Graph application Mail.Send and mailbox access restricted to the approved sender.

Publication enqueues a notification in the same transaction. After three minutes the worker selects active scoped USER accounts with open work and rechecks eligibility at delivery. A new publication supersedes older queued notices. Rollback suppresses pending notices and schedules corrections to already notified users. RCA submission creates a separate CM5 review notice. No finding content is sent. Links require sign-in.

Review report_notice by section_id, kind and status. A recipient_id of zero represents a routing task. For RCA, batch_id stores the submission UUID. Inspect UNMAPPED for unresolved routes and FAILED after five attempts. SUPPRESSED means eligibility changed. SENT means Graph accepted the request. Delivery is at-least-once if a process stops after acceptance but before acknowledgement. A rerouted CM5 can use the live queue. The worker does not send periodic reminder emails.

Validate against a restricted mailbox with mapped, unmapped and reassigned cases, including withdrawal, a rejected token and a second RCA submission. Confirm the configured issuer and unique name mappings before enabling.
