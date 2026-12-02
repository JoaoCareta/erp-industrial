alter table item add is_subproduct boolean not null default false,
    add constraint material_subproduct_only check (not is_subproduct or kind = 'material');
