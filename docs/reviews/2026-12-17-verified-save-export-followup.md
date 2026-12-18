# Verified manual save ZIP exports

The Saves page can now export an existing local backup as well as a freshly made one. The manual picker export writes the ZIP, closes the destination, and reopens it. It requires the same byte count and SHA-256 as the bytes read from the local ZIP. The reads are streamed and bounded by the local archive length.

An incomplete write or unverifiable readback reports failure. The external file is not automatically deleted, and the local ZIP and live save are left unchanged. Readback verifies the transfer, not cloud durability, source health, or a restore of the user's actual save. No migration, automatic linked-folder backup, automatic restore, or cleanup policy was changed.

Host tests export a real synthetic local ZIP, import it in a separate disposable save root, and compare the restored file byte for byte. Altered, truncated, overlong, and unreadable copies fail verification; a failed write also fails before readback. Android document-provider readback and cross-device restore still need a controlled device pass.
