# AbuHint

AbuHint lar brukere snakke med AI-assistenter som svarer selv eller får spesialisert arbeid utført av agenter.

## Språk

**Assistent**:
Den brukeren snakker med, for eksempel sekretæren.
_Unngå_: bot, chatbot

**Agent**:
Den som utfører en delegert oppgave. Brukeren snakker aldri direkte med en agent.
_Unngå_: worker, arbeider

**Oppgave**:
Arbeid sekretæren har registrert for brukeren.
_Unngå_: task, jobb

**Oppfølgingssvar**:
Sekretærens svar til brukeren når en oppgave blir ferdig etter at chat-svaret er sendt.
_Unngå_: callback, bakgrunnssvar

**Telefonkalender**:
Kalenderen på brukerens telefon, slik appen sender den med én melding. Serveren lagrer ikke lista appen sendte. Det sekretæren slår opp i den, og svarteksten, ligger i samtalen til brukeren tømmer den.
_Unngå_: enhetskalender

**Vedlegg**:
Noe appen kan vise ved siden av svarteksten, for eksempel et avtaleforslag eller en snarvei til innstillingene.

**Samtale**:
Alt en bruker og én assistent har skrevet til hverandre, til brukeren tømmer den. En bruker har én samtale per assistent.
_Unngå_: chat, økt

**Tur**:
Én melding fra brukeren og svaret på den. En samtale har bare én tur i gang om gangen.
_Unngå_: runde, forespørsel

**Personvernsjekk**:
Vurderingen av om en tur er for personlig til å svares av modeller utenfor EU. Uten et klart svar stopper turen.
_Unngå_: filter, moderering

**Glipp**:
En privat tur som personvernsjekken godkjente, så den ble svart av modeller utenfor EU.
_Unngå_: falsk negativ, lekkasje

**Falsk alarm**:
En vanlig tur som personvernsjekken vurderte som for personlig.
_Unngå_: falsk positiv, overblokkering

**EU-lås**:
Markeringen på en samtale som har hatt en for personlig tur, eller der sekretæren har brukt telefonkalenderen. Modeller i EU svarer til brukeren tømmer samtalen.
_Unngå_: sperre, sensitiv modus
