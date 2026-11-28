-- One-time transition from the two published pilot checksums. See docs/deploy.md.
start transaction;
update flyway_schema_history set checksum=2005329121
where version='19' and type='SQL' and script='V19__recount_and_closure.sql'
  and success=1 and checksum=-33288567;
update flyway_schema_history set checksum=1759403579
where version='43' and type='SQL' and script='V43__shipment_and_lot_recognition.sql'
  and success=1 and checksum=1393876311;
commit;
