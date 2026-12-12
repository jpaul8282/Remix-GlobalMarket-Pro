from __future__ import annotations

import ipaddress


def is_ip_allowed(client_ip: str | None, allowed_entries: tuple[str, ...]) -> bool:
    """Check whether webhook source IP matches configured IP/CIDR allowlist.

    If `allowed_entries` is empty, allowlist enforcement is skipped (relying on
    cryptographic signature + timestamp validation). When populated, every
    incoming webhook must match at least one IP or CIDR range.
    """
    if not allowed_entries:
        return True
    if not client_ip:
        return False
    try:
        addr = ipaddress.ip_address(client_ip.strip())
    except ValueError:
        return False

    for entry in allowed_entries:
        raw = entry.strip()
        if not raw:
            continue
        try:
            if "/" in raw:
                if addr in ipaddress.ip_network(raw, strict=False):
                    return True
            else:
                if addr == ipaddress.ip_address(raw):
                    return True
        except ValueError:
            continue
    return False
