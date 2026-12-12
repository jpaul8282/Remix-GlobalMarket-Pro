from __future__ import annotations

from fastapi import Depends, Header, HTTPException, Request, status

from app.core.jwt_auth import (
    JwtVerificationError,
    SupabasePrincipal,
    extract_bearer_token,
    verify_supabase_jwt,
)


def get_current_principal(
    request: Request,
    authorization: str | None = Header(default=None, alias="Authorization"),
    x_user_id: str | None = Header(default=None, alias="X-User-Id"),
) -> SupabasePrincipal:
    """FastAPI dependency enforcing Supabase JWT Bearer authentication."""
    settings = getattr(request.app.state, "settings", None)
    jwt_secret = getattr(settings, "supabase_jwt_secret", "") if settings else ""
    audience = getattr(settings, "supabase_jwt_audience", "authenticated") if settings else "authenticated"

    if authorization:
        try:
            token = extract_bearer_token(authorization)
            if not token:
                raise JwtVerificationError("Empty Bearer token")
            return verify_supabase_jwt(
                token,
                jwt_secret=jwt_secret,
                expected_audience=audience,
            )
        except JwtVerificationError as exc:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail=str(exc),
                headers={"WWW-Authenticate": "Bearer"},
            ) from exc

    # When SUPABASE_JWT_SECRET is configured, Bearer JWT is strictly required.
    if jwt_secret:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing Authorization Bearer token",
            headers={"WWW-Authenticate": "Bearer"},
        )

    if x_user_id and x_user_id.strip():
        return SupabasePrincipal(user_id=x_user_id.strip(), role="authenticated", aal="aal1")

    raise HTTPException(
        status_code=status.HTTP_401_UNAUTHORIZED,
        detail="Missing authentication credentials",
        headers={"WWW-Authenticate": "Bearer"},
    )


def get_authenticated_user_id(
    principal: SupabasePrincipal = Depends(get_current_principal),
) -> str:
    return principal.user_id


def require_compliance_reader(
    principal: SupabasePrincipal = Depends(get_current_principal),
    x_user_role: str | None = Header(default=None, alias="X-User-Role"),
) -> SupabasePrincipal:
    import os

    app_env = os.getenv("APP_ENV", "development").strip().lower()
    is_admin_jwt = principal.role.lower() in {"admin", "service_role"}
    if app_env == "production" and not is_admin_jwt:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Admin role required")
    return principal


def require_admin_actor(
    request: Request,
    authorization: str | None = Header(default=None, alias="Authorization"),
    x_user_role: str | None = Header(default=None, alias="X-User-Role"),
    x_admin_actor: str | None = Header(default=None, alias="X-Admin-Actor"),
    x_user_id: str | None = Header(default=None, alias="X-User-Id"),
) -> str:
    """Enforce admin authorization via verified Supabase JWT (with dev-only header fallback when JWT secret is unset)."""
    import os

    app_env = os.getenv("APP_ENV", "development").strip().lower()
    settings = getattr(request.app.state, "settings", None)
    jwt_secret = getattr(settings, "supabase_jwt_secret", "") if settings else ""
    audience = getattr(settings, "supabase_jwt_audience", "authenticated") if settings else "authenticated"

    if authorization or jwt_secret or app_env == "production":
        if not authorization:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Missing Authorization Bearer token",
                headers={"WWW-Authenticate": "Bearer"},
            )
        try:
            token = extract_bearer_token(authorization)
            if not token:
                raise JwtVerificationError("Empty Bearer token")
            principal = verify_supabase_jwt(
                token,
                jwt_secret=jwt_secret,
                expected_audience=audience,
            )
        except JwtVerificationError as exc:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail=str(exc),
                headers={"WWW-Authenticate": "Bearer"},
            ) from exc

        is_admin_jwt = principal.role.lower() in {"admin", "service_role"}
        is_dev_role_header = app_env != "production" and (x_user_role or "").strip().lower() == "admin"
        if not (is_admin_jwt or is_dev_role_header):
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Admin role required")
        return (x_admin_actor or "").strip() or principal.user_id

    if (x_user_role or "").strip().lower() != "admin":
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Admin role required")
    actor = (x_admin_actor or x_user_id or "").strip()
    if not actor:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Missing X-Admin-Actor")
    return actor
