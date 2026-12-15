-- SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
-- SPDX-License-Identifier: Apache-2.0

CREATE TABLE public.admin_elevation (
    id                  bigserial                   PRIMARY KEY,
    version             integer                     NOT NULL,
    -- Deliberately not a foreign key: offboarding hard-deletes members, and the elevation row must outlive
    -- the member as audit history. member_external_id, member_email and member_name are copies taken at request time.
    member_id           integer                     NOT NULL,
    member_external_id  character varying(50)       NOT NULL,
    member_email        character varying(255),
    member_name         text,
    -- Hard ceiling; the enforced limit is app.admin.elevation.reason-max-length (default 200, max 500).
    reason              text                        NOT NULL CHECK (char_length(reason) <= 500),
    start_ts            timestamp without time zone NOT NULL,
    end_ts              timestamp without time zone NOT NULL,
    ended_early_ts      timestamp without time zone,
    create_user         character varying(50),
    create_ts           timestamp without time zone,
    update_user         character varying(50),
    update_ts           timestamp without time zone
);

CREATE INDEX admin_elevation_member_ext_id_end_ts ON public.admin_elevation (member_external_id, end_ts);
CREATE INDEX admin_elevation_start_ts             ON public.admin_elevation (start_ts);

ALTER TABLE public.audit_log ADD COLUMN elevation_id bigint NULL REFERENCES public.admin_elevation (id);
CREATE INDEX audit_log_elevation_id ON public.audit_log (elevation_id);
