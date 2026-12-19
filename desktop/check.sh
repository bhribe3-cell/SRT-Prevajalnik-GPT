set -eu
cd "$(dirname "$0")"
python3 prepare.py
ln -sfn ../../app/src/main/assets build/assets
ln -sfn ../vision.py build/vision.py
ln -sfn ../desktop.txt build/desktop.txt
java -ea -Dsrt.home=build -Dsrt.data=build -cp "build/*" si.srtprevajalnik.gpt.Checks
