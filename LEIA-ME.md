# Mapeador Mini 3

App Android que voa o DJI Mini 3 sozinho, em linhas paralelas (grade), e tira as fotos para gerar nuvem de pontos e ortofoto. O app captura as fotos; a nuvem de pontos é montada depois, num programa de fotogrametria (por exemplo o WebODM, que é gratuito).

**Situação:** o código foi conferido contra o kit oficial da DJI (Mobile SDK v5, versão 5.21.0) e testado em simulação no computador. **Ainda não voou num drone de verdade.** Siga o roteiro de testes abaixo, na ordem, antes de usar no galpão.

## Novidades da versão 1.1

- **Barra de emergência fixa** embaixo da tela: PAUSAR/CONTINUAR, ASSUMIR CONTROLE e VOLTAR PARA CASA (segurar o botão vermelho volta na hora).
- **Faixa de status com cores** sobre o mapa: drone, bateria, GPS, altura e bateria do celular, em verde, amarelo ou vermelho.
- **Avisos com som e vibração**, numa faixa colorida sobre o mapa que fica até ser tocada.
- **Importar área (KML/KMZ)**: desenhe o contorno no Google Earth, salve como KML e abra no app (pelo botão ou por "Abrir com" no WhatsApp/Drive).
- **Sugerir altura segura**: consulta prédios, torres, postes e árvores no OpenStreetMap e o relevo (SRTM, OpenTopoData), gratuitos e sem chave. É uma sugestão para conferir no local.
- **Voo de reconhecimento**: sobe na vertical na decolagem até uma altura alta, contorna a área tirando fotos em 48 MP, tira em cada canto uma foto inclinada (45°) olhando para o centro, e volta. Serve para olhar o local antes de escolher a altura do levantamento.
- **Resolução da foto** (12 ou 48 MP) com o detalhe no chão (cm por pixel) para a altura digitada.
- **Teste de câmera** (cartão, espaço, foto de teste) e **ajuste automático** da câmera no início de cada voo (modo, 4:3, JPEG, exposição -0,3 EV, balanço de branco fixo, foco automático, câmera a -90°). O que o Mini 3 não aceitar é avisado e o resto segue.
- **Simular voo (sem drone)**: roda a lógica de voo com um drone virtual no mapa, troca a bateria quando ela acaba e mostra fotos, tempo e baterias.
- **Prévia do terreno**: a cada foto, uma miniatura do vídeo ao vivo aparece no mapa no lugar que a foto cobre. É aproximada; a ortofoto de verdade sai no WebODM.

## Por que "virtual stick"

O Mini 3 não aceita missões de waypoint no firmware (a DJI confirmou isso para a linha Mini 3). Por isso o app pilota o drone pelo "virtual stick": 10 vezes por segundo ele manda "ande para a frente a X m/s, com o nariz para tal rumo, a tal altura". É o mesmo caminho que apps como Dronelink e Map Pilot usam no Mini 3.

Requisitos:
- Controle **DJI RC-N1** (o que usa o celular como tela). O DJI RC, com tela própria, não roda apps de terceiros.
- Celular **Android de 64 bits**.
- Internet no celular na primeira vez que abrir o app (para a DJI liberar a chave).

## Passo 1. Pegar a chave do app na DJI (é sua, só você pode fazer)

1. Crie uma conta de desenvolvedor em developer.dji.com (pode ser a mesma conta DJI).
2. Vá em **User Center > Apps > Create App**.
3. Preencha: tipo **Mobile SDK**, plataforma **Android**, **Package Name: `com.mapeador.mini3`** (tem que ser exatamente esse).
4. Confirme pelo e-mail que a DJI manda e copie a **App Key**.

## Passo 2. Gerar o APK (escolha um caminho)

**Opção A, Android Studio (no computador):**
1. Instale o Android Studio (developer.android.com/studio).
2. Abra a pasta `MapeadorMini3`.
3. No arquivo `gradle.properties`, troque `COLE_SUA_CHAVE_AQUI` pela App Key.
4. Menu **Build > Build App Bundle(s) / APK(s) > Build APK(s)**. O arquivo sai em `app/build/outputs/apk/debug/app-debug.apk`.

**Opção B, GitHub (sem instalar nada):**
1. Crie um repositório **privado** no GitHub e envie esta pasta.
2. Em **Settings > Secrets and variables > Actions**, crie o segredo `DJI_API_KEY` com a App Key.
3. Em **Actions > Gerar APK > Run workflow**. O APK aparece para baixar no fim da execução. Essa execução também roda os testes automáticos.

Instale o APK no celular (o Android vai pedir para permitir "instalar apps desconhecidos").

## Passo 3. Preparar o drone (no DJI Fly, antes)

- Atualize o firmware do drone e do controle.
- Calibre a bússola num lugar aberto, longe de metal.
- Em **Segurança**: altura de retorno (RTH) acima de tudo na área (prédios, árvores, postes); ação em perda de sinal = **Retornar para casa**; limite de altura de pelo menos a altura da missão.
- **Feche o DJI Fly** antes de abrir o Mapeador (os dois disputam o controle pelo cabo USB).
- No Mapeador, toque em **Entrar na conta DJI**. Sem isso, o drone pode ficar limitado a 30 m de altura.

## Como pegar o controle de volta a qualquer momento

- **Mude a chave do controle de N para C ou S.** Isso devolve o voo ao controle remoto na hora (regra da própria DJI). É o jeito mais rápido.
- Ou toque em **ASSUMIR CONTROLE** no app.
- **Atenção:** só mexer nos sticks **não** devolve o controle enquanto o app está pilotando.
- **VOLTAR PARA CASA** aciona o retorno automático do próprio drone.

## Roteiro de testes, do mais seguro ao voo real

Faça um de cada vez. Só passe para o próximo se o anterior deu certo.

**T0. No chão, motores desligados.** Abra o app com o controle ligado ao celular. Confira se aparecem: "app liberado pela DJI", "Drone conectado", GPS com 10 ou mais satélites, bateria e a posição do drone no mapa.

**T1. Simulador da DJI, SEM HÉLICES.** Tire as hélices. Marque uma área pequena no mapa (uns 40 × 40 m), toque em **Simulador (sem hélices)** e depois em **INICIAR MISSÃO**. O drone fica no chão, mas o app "voa" a missão inteira no mapa. Confira se ele segue as linhas e se o contador de fotos sobe. Toque em **Desligar simulador** e desligue e ligue o drone no fim. *Não sei se o Mini 3 aceita o simulador da DJI; se o app avisar que não ligou, pule para o T2.*

**T2. Teste de direção, 15 m.** Campo aberto, sem pessoas, sem vento forte. Decole pelo controle, suba até uns 10 m e, **antes do teste, pratique mudar a chave N → C e voltar para N** para sentir como você retoma o controle. Depois toque em **Teste de direção (15 m)**: o drone deve ir 15 m para o **norte**, a 2 m/s, voltar e parar. Se ele for para qualquer outro lado, mude a chave na hora. O app também para sozinho se o drone se afastar do ponto.

**T3. Missão pequena.** Área livre de uns 40 × 40 m, altura 30 m, "parar em cada foto" ligado. Fique com o dedo perto da chave. Confira as fotos no cartão no fim.

**T4. Galpão.** Só depois do T3. Escolha altura acima de tudo na área. Para modelo 3D do galpão, ligue a **grade cruzada**.

## Travas de segurança do app

- Altura máxima 120 m e nunca acima do limite configurado no drone.
- Para começar: GPS com 10+ satélites e nível 4+, bateria 35%+, drone conectado, app liberado pela DJI, área a até 500 m do drone e a até 800 m da decolagem.
- Bateria baixa (nível que a DJI calcula para voltar + 8%, ou 20%): volta para casa e guarda onde parou. Depois de trocar a bateria, **Retomar missão** continua daquele ponto.
- GPS fraco por 3 s, sinal perdido ou chave de modo mudada: o app solta o controle na hora.
- Se o drone se afastar do ponto em vez de se aproximar (10 m), sair 25 m da linha, demorar demais ou ficar 8 m fora da altura: o app para.
- Se o app travar ou o celular desconectar, os comandos param de chegar e o drone fica pairando. Se o sinal do controle cair, vale a configuração do DJI Fly (retornar para casa).
- Cada voo gera um registro em `Android/data/com.mapeador.mini3/files/voos/`.

**O Mini 3 não tem sensor de obstáculos para a frente nem para os lados.** O app não desvia de nada: a altura precisa ficar acima de tudo. Decole longe de telhas e estruturas de metal (confundem a bússola). Mantenha o drone sempre à vista e siga as regras da ANAC e do DECEA para o local.

## O que foi testado e o que não foi

Testado no computador:
- Compilação de todo o app contra o kit da DJI 5.21.0 e o mapa (osmdroid).
- 26 testes automáticos (`app/src/test`): cálculo da grade (cobertura, espaçamento, zigue-zague, áreas giradas e irregulares, recusa de dados ruins), navegação e a missão inteira com um drone simulado: vento de até 8 m/s, ruído no GPS, bateria acabando e retomada, você assumindo o controle, sinal caindo, GPS fraco, foto que falha, decolagem recusada e, de propósito, eixos e bússola com convenção errada (nos testes, o app parou o drone antes de ele se afastar 60 m da área; com o eixo invertido, antes de 40 m).

Só dá para testar com o drone:
- Se o Mini 3 aceita o virtual stick e o simulador exatamente como a documentação diz.
- Se "para a frente" e o rumo do nariz funcionam como no exemplo oficial da DJI (é isso que o T2 confere).
- Precisão real das paradas, nitidez das fotos e tempo de voo.
- Login na conta DJI e limite de 30 m.

## Ajustes da grade

- **Altura:** mais alto = menos fotos e menos detalhe. A 40 m, cada pixel cobre ~1,4 cm.
- **Sobreposição:** 80% frontal e 70% lateral é um bom padrão para nuvem de pontos.
- **Parar em cada foto:** fotos mais nítidas (o Mini 3 tem obturador eletrônico), voo mais lento.
- **Direção das linhas:** vazio = ao longo do lado mais comprido da área.
- **Mapa:** começa em imagem de satélite (Esri World Imagery, gratuita, sem chave nem cadastro). O botão do painel troca para mapa de ruas (OpenStreetMap). As imagens já abertas ficam guardadas no celular e aparecem sem internet; abra a área em casa antes de ir a campo.
- Marque a área tocando no mapa, levando o drone a cada canto e tocando em **Marcar posição do drone**, ou colando coordenadas (uma por linha, "latitude, longitude", como o Google Maps copia).
