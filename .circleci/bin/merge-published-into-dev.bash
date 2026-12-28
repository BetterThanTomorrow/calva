git config --global user.email "$GITHUB_USER_EMAIL"
git config --global user.name "$GITHUB_USER_NAME"
# The version bump is pushed to dev at about the same time, and then this push is rejected
for _ in {1..5}; do
  git fetch
  git switch -C dev origin/dev
  git merge origin/published --no-ff -m "Merge branch published into dev [skip ci]"
  git push origin HEAD && exit
  sleep 2
done
exit 1
