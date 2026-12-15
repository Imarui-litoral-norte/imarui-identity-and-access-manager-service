alter table ima_identities
    drop constraint ck_identity_contact,
    alter column primary_email drop not null,
    alter column primary_email_id drop not null,
    alter column primary_email_type drop not null,
    alter column primary_email_verified drop not null,
    alter column primary_email_created_at drop not null,
    add constraint ck_identity_contact check (
        (kind = 'PERSON' and primary_email is null and primary_email_id is null
         and primary_email_type is null and primary_email_verified is null
         and primary_email_created_at is null and primary_email_verified_at is null)
        or (primary_email is not null and primary_email_id is not null
            and primary_email_type is not null and primary_email_verified is not null
            and primary_email_created_at is not null)
    );
