case "$1" in
discover) pip install -q huggingface_hub litert-lm-api 1>&2; python3 discover.py;;
esac
