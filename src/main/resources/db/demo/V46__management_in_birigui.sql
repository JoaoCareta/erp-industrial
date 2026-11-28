insert into operational_grant(group_id,plant_id,account_id,action,enabled)
select 'grupo-demo','birigui','00000000-0000-4000-8000-000000000007',action,true
from operational_action where action in ('dashboard.read','dashboard.management','sales.read','outsourcing.read');
