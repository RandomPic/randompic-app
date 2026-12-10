# Modèle embarqué de classification (issue #36)

- `mobilenet_v2_1.0_224_quant.tflite` : MobileNet V2 (1.0, 224), quantifié, entraîné sur ImageNet
  (ILSVRC-2012). Source : `https://storage.googleapis.com/download.tensorflow.org/models/tflite_11_05_08/mobilenet_v2_1.0_224_quant.tgz`
  (TensorFlow, licence Apache 2.0). SHA-256 : `f08d447cde49b4e0446428aa921aff0a14ea589fa9c5817b31f83128e9a43c1d`.
- `imagenet_labels.txt` : les 1 001 étiquettes du modèle, `background` d'abord. Source :
  `https://storage.googleapis.com/download.tensorflow.org/data/ImageNetLabels.txt` (Apache 2.0).
  SHA-256 : `536feacc519de3d418de26b2effb4d75694a8c4c0063e36499a46fa8061e2da9`.

Entrée : image RGB 224 × 224, octets non signés. Sortie : 1 001 logits quantifiés (uint8), à
déquantifier puis passer en softmax (`ImageNetCategories.scoresFromQuantizedLogits`).

Le modèle tourne sur le téléphone avec LiteRT (`com.google.ai.edge.litert:litert`), sans aucun
envoi réseau.
