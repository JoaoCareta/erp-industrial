-- Local demonstration only. Match accounts by issuer and immutable subject.
insert into account(id,group_id,issuer,subject,name,directory_login) values ('6fe7523b-39cd-46fc-8f93-2eddaa926d00','mundo-eduk','${issuer}','6fe7523b-39cd-46fc-8f93-2eddaa926d00','João Otávio','joao.otavio');
insert into assignment(group_id,account_id,role_id,plant_id,sector_id) values ('mundo-eduk','6fe7523b-39cd-46fc-8f93-2eddaa926d00','admin',null,null);
insert into account(id,group_id,issuer,subject,name,directory_login) values ('6fe7523b-39cd-46fc-8f93-2eddaa926d01','mundo-eduk','${issuer}','6fe7523b-39cd-46fc-8f93-2eddaa926d01','Eder Araújo','eder.araujo');
insert into assignment(group_id,account_id,role_id,plant_id,sector_id) values ('mundo-eduk','6fe7523b-39cd-46fc-8f93-2eddaa926d01','admin',null,null);
