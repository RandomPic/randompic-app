# Transcriptions de parties

Chaque fichier est la transcription d'une partie jouée sur le faux transport, à graine fixe
(issue #84) : chaque message envoyé, tel qu'il passe sur le fil, et chaque envoi de photo, dans
l'ordre, avec l'heure virtuelle depuis le début de l'enregistrement. Les scénarios sont dans
`shared/src/commonTest/kotlin/com/randompic/session/GameTranscriptScenarios.kt`.

`GameTranscriptsTest` rejoue chaque scénario et compare sa transcription au fichier, sur la JVM, dans
les tests Android sur la JVM et sur le simulateur iOS. Les vecteurs de `protocol/vectors/` vérifient
le format des messages ; ces transcriptions vérifient que le déroulé d'une partie est le même une fois
le code compilé pour chaque plateforme (horloge, aléatoire, tri, nombres).

## Quand une transcription change

Un changement voulu du déroulé (moteur, contrôleurs, protocole) change les transcriptions : la PR qui
le fait les régénère, comme les vecteurs. `./gradlew :shared:jvmTest` écrit les nouvelles dans
`shared/build/transcripts/actual/` et le message d'échec le dit ; relis le diff avant de les copier
ici. Une transcription qui change sans changement voulu est un bug.

Une entrée par ligne, pour qu'un diff montre les messages qui ont changé.
