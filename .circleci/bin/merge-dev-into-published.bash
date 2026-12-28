git config --global user.email "$GITHUB_USER_EMAIL"
git config --global user.name "$GITHUB_USER_NAME"
# If someone else pushes to published at the same time, this push is rejected
for _ in {1..5}; do
  git fetch
  git switch -C published origin/published
  git merge origin/dev --no-ff -m "Merge branch dev into published"
  git push origin HEAD && exit
  sleep 2
done
exit 1
