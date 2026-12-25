P="pip install -q"
fonts() { sudo apt-get install -y -q fonts-roboto fonts-dejavu-core ffmpeg >/dev/null 2>&1; }
case "$1" in
sico2b|sico08b)  export SC=0.6; fonts; $P huggingface_hub jinja2 pillow 1>&2
  U=$(curl -sL -H "Authorization: Bearer $GH" https://api.github.com/repos/ggml-org/llama.cpp/releases | python3 -c "import json,sys; [print(a['browser_download_url']) or sys.exit() for r in json.load(sys.stdin) for a in r['assets'] if 'ubuntu-x64' in a['name'] and not any(k in a['name'] for k in ('vulkan','cuda','rocm','sycl','openvino'))]"); echo "$U"
  mkdir -p dl llama; curl -sL "$U" -o dl/l; tar xf dl/l -C dl 2>/dev/null || unzip -q dl/l -d dl; B=$(dirname $(find dl -name llama-server | head -1)); cp -a $B/. llama/; export LD_LIBRARY_PATH=$PWD/llama
  python3 screens.py
  if [ $1 = sico2b ]; then python3 sico.py Sico-2B Xylolabs/Sico-GUI-2B-GGUF d83b74c68703e749ab827eb697b04abb99346601 Sico-GUI-2B-Q4_K_M.gguf mmproj-Q8_0.gguf; else python3 sico.py Sico-0.8B Xylolabs/Sico-GUI-0.8B-GGUF 418944d6b925c11b0c84ec0bf4e83cf043e82f1a Sico-GUI-0.8B-Q4_K_M.gguf mmproj-Q8_0.gguf; fi;;
gemma) fonts; $P huggingface_hub litert-lm-api pillow 1>&2; python3 gemma_steps.py;;
media) fonts; $P huggingface_hub litert-lm-api pillow gtts 1>&2; for m in image audio; do python3 media.py $m; done;;
forms) $P huggingface_hub litert-lm-api 1>&2; python3 forms.py;;
graphC) $P huggingface_hub litert-lm-api 1>&2; python3 graph.py C;;
graphD) $P huggingface_hub litert-lm-api 1>&2; python3 graph.py D;;
graphE) $P huggingface_hub litert-lm-api 1>&2; python3 graph2.py;;
graphF) $P huggingface_hub litert-lm-api 1>&2; python3 graph3.py F;;
graphG) $P huggingface_hub litert-lm-api 1>&2; python3 graph4.py;;
graphH) $P huggingface_hub litert-lm-api 1>&2; python3 graph5.py;;
build) git clone -q --depth 1 -b testing https://github.com/paraspipre/scroll-guard sg 1>&2; cd sg; date
  (timeout 900 gradle :app:compileDebugKotlin > ../b.log 2>&1; echo "exit $?" >> ../b.log; date >> ../b.log) &
  for i in $(seq 1 45); do sleep 10; grep -q "^exit" ../b.log && break; [ $i = 30 ] && for p in $(jps -q); do timeout 20 jstack $p 2>/dev/null | grep -E '"(main|Execution worker|RMI|.*[Cc]ompile)' -A45 | grep -E "^\"|at (org.jetbrains|java.util.regex)" | head -60; done; done
  tail -5 ../b.log; grep -E "^e: |^w: .*deprecat|FAILED|What went|429|Could not" ../b.log | head -40 | cut -c1-300;;
graphI) $P huggingface_hub litert-lm-api 1>&2; python3 graph6.py;;
meaning) $P huggingface_hub litert-lm-api 1>&2; python3 meaning.py;;
super) $P huggingface_hub litert-lm-api 1>&2; python3 super.py;;
learnA) $P huggingface_hub litert-lm-api 1>&2; python3 learn.py A;;
learnB) $P huggingface_hub litert-lm-api 1>&2; python3 learn.py B;;
photos) fonts; sudo apt-get install -y -q fonts-noto-core >/dev/null 2>&1; $P huggingface_hub litert-lm-api pillow 1>&2; python3 photos.py;;
wake) sudo apt-get install -y -q espeak-ng ffmpeg >/dev/null 2>&1; $P vosk gtts 1>&2; curl -sSfL --retry 3 -o us.zip https://huggingface.co/rhasspy/vosk-models/resolve/main/en/vosk-model-small-en-us-0.15.zip; unzip -q us.zip; python3 wake.py vosk-model-small-en-us-0.15 2>/dev/null;;
research) $P huggingface_hub litert-lm-api playwright 1>&2; playwright install --with-deps chromium 1>&2; python3 research.py;;
req) $P huggingface_hub litert-lm-api 1>&2; python3 req.py;;
probe) $P playwright 1>&2; playwright install --with-deps chromium 1>&2; python3 probe.py;;
missions) $P huggingface_hub litert-lm-api 1>&2; python3 missions.py;;
taste) $P huggingface_hub litert-lm-api numpy 1>&2; python3 taste.py
  for v in 0.16.1 0.17.1 0.18.1 0.19.1 0.20.1; do rm -rf t$v; pip install -q --no-deps --target t$v litert-lm-api==$v 2>/dev/null && echo "litert-lm-api $v embedding files: $(ls t$v/litert_lm | grep -c embed)" || echo "$v not on pip"; done;;
tts) python3 --version; pip index versions kittenml 2>/dev/null | head -2; $P faster-whisper soundfile 1>&2; $P 'kittenml>=0.9.8' 1>&2 || $P git+https://github.com/KittenML/KittenTTS 1>&2; pip list 2>/dev/null | grep -i -E 'kitten|misaki|phonem|espeak'; sudo apt-get install -y -q espeak-ng >/dev/null 2>&1; python3 tts.py;;
api) for v in 0.17.1 0.18.1 0.19.1 0.20.1 0.21.0; do U=https://dl.google.com/android/maven2/com/google/ai/edge/litertlm/litertlm-android/$v/litertlm-android-$v; curl -sL $U.aar -o $v.aar; unzip -qo $v.aar classes.jar; mv classes.jar $v.jar; echo "== $v aar $(stat -c %s $v.aar) embedding classes $(unzip -l $v.jar | grep -c 'EmbeddingEngine') $(javap -v -cp $v.jar com.google.ai.edge.litertlm.Engine | grep -m2 -E 'major|mv=' | tr -d '\n') coroutines $(curl -sL $U.pom | tr -d '\n ' | grep -oE 'kotlinx-coroutines-android</artifactId><version>[^<]*' | sed 's/.*>//')"; done
  cp Api.kt Media.kt app/src/main/kotlin/
  for c in "0.16.1 2.2.20 1.10.2" "0.17.1 2.2.20 1.10.2" "0.19.1 2.2.20 1.11.0" "0.21.0 2.3.0 1.11.0" "0.21.0 2.4.0 1.11.0"; do set -- $c
    sed -E -i "s/litertlm-android:[0-9.]+/litertlm-android:$1/" app/build.gradle.kts; sed -E -i "s/(kotlin.android\"\) version \")[0-9.]+/\1$2/" build.gradle.kts; grep -q coroutines app/build.gradle.kts || sed -i 's/implementation("com.google.ai.edge.litertlm/implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:0"); implementation("com.google.ai.edge.litertlm/' app/build.gradle.kts; sed -E -i "s/kotlinx-coroutines-android:[0-9.]+/kotlinx-coroutines-android:$3/" app/build.gradle.kts
    if gradle --no-daemon -q :app:assembleDebug > g.log 2>&1; then echo "BUILD engine $1 kotlin $2 coroutines $3: OK apk $(stat -c %s app/build/outputs/apk/debug/*.apk)"; else echo "BUILD engine $1 kotlin $2 coroutines $3: FAILS"; grep -E "error|Unsupported|went wrong|incompatible" -A2 g.log | head -8 | cut -c1-300; fi; done;;
esac
