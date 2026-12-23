P="pip install -q"
fonts() { sudo apt-get install -y -q fonts-roboto fonts-dejavu-core ffmpeg >/dev/null 2>&1; }
case "$1" in
sico2b|sico08b) fonts; $P huggingface_hub jinja2 pillow 1>&2
  U=$(curl -sL -H "Authorization: Bearer $GH" https://api.github.com/repos/ggml-org/llama.cpp/releases | python3 -c "import json,sys; [print(a['browser_download_url']) or sys.exit() for r in json.load(sys.stdin) for a in r['assets'] if 'ubuntu-x64' in a['name'] and not any(k in a['name'] for k in ('vulkan','cuda','rocm','sycl','openvino'))]"); echo "$U"
  mkdir -p dl llama; curl -sL "$U" -o dl/l; tar xf dl/l -C dl 2>/dev/null || unzip -q dl/l -d dl; B=$(dirname $(find dl -name llama-server | head -1)); cp -a $B/. llama/; export LD_LIBRARY_PATH=$PWD/llama
  python3 screens.py
  if [ $1 = sico2b ]; then python3 sico.py Sico-2B Xylolabs/Sico-GUI-2B-GGUF d83b74c68703e749ab827eb697b04abb99346601 Sico-GUI-2B-Q4_K_M.gguf mmproj-Q8_0.gguf; else python3 sico.py Sico-0.8B Xylolabs/Sico-GUI-0.8B-GGUF 418944d6b925c11b0c84ec0bf4e83cf043e82f1a Sico-GUI-0.8B-Q4_K_M.gguf mmproj-Q8_0.gguf; fi;;
gemma) fonts; $P huggingface_hub litert-lm-api pillow 1>&2; python3 gemma_steps.py;;
media) fonts; $P huggingface_hub litert-lm-api pillow gtts 1>&2; python3 media.py;;
taste) $P huggingface_hub litert-lm-api numpy 1>&2; python3 taste.py
  for v in 0.16.1 0.17.1 0.18.1 0.19.1 0.20.1; do rm -rf t$v; pip install -q --no-deps --target t$v litert-lm-api==$v 2>/dev/null && echo "litert-lm-api $v embedding files: $(ls t$v/litert_lm | grep -c embed)" || echo "$v not on pip"; done;;
tts) $P kittenml soundfile faster-whisper 1>&2; sudo apt-get install -y -q espeak-ng >/dev/null 2>&1; python3 tts.py;;
api) for v in 0.16.1 0.21.0; do U=https://dl.google.com/android/maven2/com/google/ai/edge/litertlm/litertlm-android/$v/litertlm-android-$v; curl -sL $U.aar -o $v.aar; unzip -qo $v.aar classes.jar; mv classes.jar $v.jar; echo "== $v"; curl -sL $U.pom | tr -d '\n ' | grep -oE '<artifactId>[^<]*</artifactId><version>[^<]*' | sed 's/<[^>]*>/ /g'; javap -v -cp $v.jar com.google.ai.edge.litertlm.Engine | grep -m2 -E 'major|mv=' ; done
  M=https://repo1.maven.org/maven2; curl -sL $M/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.10.2/kotlinx-coroutines-core-jvm-1.10.2.jar -o co.jar; curl -sL $M/com/google/code/gson/gson/2.13.2/gson-2.13.2.jar -o gson.jar
  LATEST=$(curl -sL -H "Authorization: Bearer $GH" https://api.github.com/repos/JetBrains/kotlin/releases/latest | python3 -c "import json,sys;print(json.load(sys.stdin)['tag_name'][1:])"); echo "latest kotlin $LATEST"
  for k in 2.2.20 2.3.0 $LATEST; do curl -sL https://github.com/JetBrains/kotlin/releases/download/v$k/kotlin-compiler-$k.zip -o k.zip; rm -rf k$k; unzip -q k.zip -d k$k || continue
    for v in 0.16.1 0.21.0; do for f in Api Media; do if k$k/kotlinc/bin/kotlinc -nowarn -cp $v.jar:co.jar:gson.jar $f.kt -d out-$k-$v-$f > c.log 2>&1; then echo "kotlin $k + engine $v + $f: compiles"; else echo "kotlin $k + engine $v + $f: FAILS"; grep -m3 error c.log | cut -c1-260; fi; done; done; done;;
esac
