# Rebuilding assets/lm.bin (the on-device language model)

Not needed to build the app (lm.bin is committed). To regenerate:

1. `pip install pyarrow english-words`; download the parquet files named in `extract.py` from Hugging Face
   (go_emotions, Anthropic/hh-rlhf human turns, OpenAssistant/oasst1 prompter turns, google/Synthetic-Persona-Chat, allenai/c4 en shard 0) into `/home/user/lmdata/`.
2. `python3 extract.py` -> `casual_train.txt`, `casual_eval.txt` (held out), `web_train.txt`.
3. `python3 make_dict.py` -> `dict.txt`.
4. `g++ -O2 -std=c++17 -o lm_build lm_build.cpp`
5. `DICT=dict.txt NONDICT_MIN=40 ./lm_build ../../app/src/main/assets/lm.bin 100000 6 4 6 4:casual_train.txt 1:web_train.txt`
   (max vocab, min unigram count, bigram prune, trigram prune, then weight:file pairs; casual text counts 4x).

Sources are open datasets (Apache-2.0 / MIT / ODC-By). Only aggregate word counts are shipped, no text.
Quality gate: `./gradlew testDebugUnitTest --tests '*LmEvalTest*' -i` (held-out sample in app/src/test/resources/eval_sample.txt).
