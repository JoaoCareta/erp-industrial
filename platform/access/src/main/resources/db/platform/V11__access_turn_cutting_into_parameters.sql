-- O corte a laser deixa de ser regra do sistema (ADR 0023). O setor que tinha a marca `cutting` ganha nos parâmetros os campos
-- que o bloco fixo mostrava: "Espessura (mm)" e "Tempo de corte". O nome que o setor já tem (em qualquer caixa) e o setor com a
-- lista cheia (20) não mudam. Idempotente: rodar de novo não muda nada. A coluna fica, sem uso, para a versão anterior da API.
update sector set parameters=json_array_append(parameters,'$',json_object('kind','number','name','Espessura (mm)'))
where cutting=1 and json_length(parameters)<20 and json_search(lower(parameters),'one','espessura (mm)',null,'$[*].name') is null;
update sector set parameters=json_array_append(parameters,'$',json_object('kind','time','name','Tempo de corte'))
where cutting=1 and json_length(parameters)<20 and json_search(lower(parameters),'one','tempo de corte',null,'$[*].name') is null;
