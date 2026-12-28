"""Identify the merged pull request that introduced this default-branch tip."""
import json
import os
import subprocess

QUERY = """query($owner: String!, $name: String!, $oid: GitObjectID!, $endCursor: String) {
  repository(owner: $owner, name: $name) {
    object(oid: $oid) {
      ... on Commit {
        associatedPullRequests(first: 100, after: $endCursor) {
          nodes { merged baseRefName baseRepository { nameWithOwner } mergeCommit { oid } }
          pageInfo { hasNextPage endCursor }
        }
      }
    }
  }
}"""


def is_merged_release(repository, branch, sha):
    owner, name = repository.split("/")
    pages = json.loads(subprocess.check_output([
        "gh", "api", "graphql", "--paginate", "--slurp", "-f", "query=" + QUERY,
        "-f", "owner=" + owner, "-f", "name=" + name, "-f", "oid=" + sha,
    ]))
    # O commit que não existe volta como nulo e para aqui com erro: sem resposta não há deploy.
    pulls = [pull for page in pages for pull in page["data"]["repository"]["object"]["associatedPullRequests"]["nodes"]]
    return any(
        pull["merged"]
        and pull["mergeCommit"]["oid"] == sha
        and pull["baseRefName"] == branch
        and pull["baseRepository"]["nameWithOwner"] == repository
        for pull in pulls
    )


if __name__ == "__main__":
    merged = is_merged_release(os.environ["GITHUB_REPOSITORY"], os.environ["DEFAULT_BRANCH"], os.environ["GITHUB_SHA"])
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf8") as output:
        print(f"merged={str(merged).lower()}", file=output)
