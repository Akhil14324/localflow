# Writes dict.txt: English dictionary (web2 + gcide) used only as a whitelist when choosing the vocabulary.  pip install english-words
from english_words import get_english_words_set
s = get_english_words_set(['web2'], lower=True, alpha=True) | get_english_words_set(['gcide'], lower=True, alpha=True)
open('dict.txt', 'w').write("\n".join(sorted(x for x in s if 2 <= len(x) <= 20)) + "\n")
