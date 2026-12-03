-- Demonstração local: a Mundo Eduk atende localhost; o grupo de demonstração fica sem endereço próprio.
update tenant set web_host = 'localhost' where group_id = 'mundo-eduk';
