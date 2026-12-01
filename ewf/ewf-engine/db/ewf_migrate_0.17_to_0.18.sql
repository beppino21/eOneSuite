-- eWF: migrazione schema 0.17 -> 0.18
-- Login tramite identity provider (OIDC, prova SSO con Keycloak). Le colonne idp_issuer / idp_subject di
-- ewf_org.app_user esistono gia' (con il vincolo UNIQUE): al primo accesso eWF aggancia l'utente con lo stesso
-- login, quindi ewf_app deve poterle aggiornare. Nessuna modifica di tabelle.
-- Eseguire come ewf_owner.
BEGIN;

GRANT UPDATE (idp_issuer, idp_subject) ON ewf_org.app_user TO ewf_app;

COMMIT;
