# 0048: o domínio não usa biblioteca de JSON nem de imagem

Data: 30/12/2026. Situação: aceita. Completa a regra de camadas do [ADR 0013](0013-harness-confere-o-comportamento.md); o corpo das versões continua o do [ADR 0004](0004-publicacao-com-corpo-gravado.md).

## Contexto

O domínio já não conhecia Spring, JDBC nem o Jackson 3, mas ainda trazia duas coisas de fora: a anotação que diz quando um campo fica fora do JSON e o `ImageIO` do JDK, que decodifica a foto. A forma do JSON é assunto de quem o escreve, e abrir um arquivo de imagem é assunto de quem lê o arquivo; a regra é só o que se aceita.

## Decisão

- `BoundariesTest.layersPointInward` barra também `com.fasterxml..` e `javax.imageio..` nos pacotes `domain`.
- O campo que não vai escrito quando não há valor é declarado no módulo do JSON do adaptador, por mix-in: `SheetJson` para `ItemInput`, `Item`, `Sheet` e `PublicationSnapshot`; `StockJson` para `PartEntry`. O mix-in vale só para o tipo indicado, e nenhuma outra resposta muda.
- Não se muda a inclusão padrão do `JsonMapper`: ela valeria para todas as respostas, e o corpo publicado escreve como nulo quase todo campo vazio.
- O `JsonMapper` do Spring é um só: o repositório que grava a versão e a rota que a devolve usam o mesmo módulo.
- `PhotoContent` guarda as regras da foto (formato declarado, 512 KiB, 4 megapixels) e as frases da recusa. Quem lê a imagem é o `PhotoCodec`, implementado pelo `ImageIoPhotoCodec` no adaptador. Ele entrega ao domínio o formato e os pixels do cabeçalho, só decodifica o que o domínio aceitou, e devolve a imagem codificada de novo.
- Em Compras, a recusa do que não é matéria-prima sai do `PurchaseService.record`, que chama a regra do `PurchaseOrder` sob o bloqueio da fábrica. O serviço diz quais campos protegidos ficam ocultos, pela permissão, e o controller os traduz nos membros do JSON.

## Consequências

- Nada muda no JSON, nos textos nem no que está gravado.
- Os dois mutantes de liberação de recurso que o [ADR 0007](0007-piso-de-mutacao.md) lista em `PhotoContent.kt` saíram da conta: o código está no `ImageIoPhotoCodec.kt`, e o alvo da mutação é só o domínio.
- Um campo novo do domínio que deva ficar fora do corpo quando vazio pede a linha no mix-in do tipo. O teste que escreve o JSON com um `JsonMapper` próprio precisa registrar o módulo do contexto.
- `PublishedBodyTest` fixa, byte a byte, o corpo que uma publicação nova grava, com e sem os campos do kit. `PhotoContentTest` prova que a imagem grande é recusada só com o cabeçalho.
- O nome do campo no mix-in precisa ser o do domínio: um campo renomeado só de um lado volta a ser escrito vazio, e o `PublishedBodyTest`, o `PartStockRulesTest` e o `PartStageRulesTest` reprovam.

## Justificativa na documentação

- [Jackson: mix-ins](https://github.com/FasterXML/jackson-docs/wiki/JacksonMixInAnnotations): a anotação do mix-in é ligada ao tipo de destino pelo nome e pela assinatura do método, e o corpo dos métodos é ignorado; por isso uma interface basta.
- [Jackson 3: SimpleModule](https://www.javadoc.io/static/tools.jackson.core/jackson-databind/3.1.0/tools.jackson.databind/tools/jackson/databind/module/SimpleModule.html): `setMixInAnnotation` recebe o tipo de destino e o mix-in, e as anotações valem como se estivessem no próprio tipo.
- [Spring Boot: JSON](https://docs.spring.io/spring-boot/4.0/how-to/spring-mvc.html): todo bean `JacksonModule` é registrado no `JsonMapper` da aplicação. É o que faz o módulo do adaptador valer na gravação e na resposta.
- [Java: ImageReader](https://docs.oracle.com/en/java/javase/25/docs/api/java.desktop/javax/imageio/ImageReader.html): `getWidth` e `getHeight` devolvem o tamanho da imagem, e `read` é quem a devolve inteira; a conta dos pixels cabe entre os dois.
