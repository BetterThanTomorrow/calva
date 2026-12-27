git config --global user.email "$GITHUB_USER_EMAIL"
git config --global user.name "$GITHUB_USER_NAME"
git switch dev
npm run bump-version
git pull
git add .
git commit -m "Bring on version $(node -p "require('./package').version")!"
# The merge of published into dev is pushed at about the same time, and then this push is rejected
for _ in {1..5}; do
  git push origin HEAD && exit
  sleep 2
  git pull --rebase
done
exit 1
