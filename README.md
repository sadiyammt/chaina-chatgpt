# Gloun Vault 1.0

Gloun is the Vault-only edition based on the latest OrviX 2.13 source package. It retains the existing OrviX Cloudflare Worker activation/chunk API and Telegram Bot configuration, while all eligible newly detected files are first copied into an app-private 5 GiB vault. Uploads are sent from the vault copy; the vault copy is deleted only after upload confirmation.

See `GLOUN_VAULT_README_BN.txt` for behavior, limits, and known Android background-execution constraints.
