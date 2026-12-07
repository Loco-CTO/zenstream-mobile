from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[1]
RELEASE = ROOT / ".github" / "workflows" / "release.yaml"
if not RELEASE.is_file():
    RELEASE = ROOT / ".github" / "workflows" / "release.yml"


def job_block(workflow: str, name: str) -> str:
    match = re.search(
        rf"(?ms)^  {re.escape(name)}:\s*\n(.*?)(?=^  [a-zA-Z0-9_-]+:\s*$|\Z)",
        workflow,
    )
    if not match:
        raise AssertionError(f"Missing release job: {name}")
    return match.group(1)


class CandidateFirstWorkflowTest(unittest.TestCase):
    def test_new_candidate_persists_the_version_with_its_rc_suffix(self) -> None:
        workflow = RELEASE.read_text(encoding="utf-8")
        candidate = job_block(workflow, "candidate")
        tag = candidate.index('tag="$tag-rc.$RC_NUMBER"')
        version = candidate.index('version="$(release_version_from_tag "$tag")"', tag)
        self.assertGreater(candidate.index('version=$version/" version.properties', version), version)
        self.assertIn('versionName=\'$VERSION\'', job_block(workflow, "prepare-draft"))

    def test_decoder_sources_are_uploaded_and_verified_with_apk(self) -> None:
        publish = job_block(RELEASE.read_text(encoding="utf-8"), "prepare-draft")
        self.assertIn("rebuild.py --sources-only", publish)
        self.assertIn('"$RUNNER_TEMP/$MEDIA3_SOURCE_NAME"', publish)
        self.assertIn('--pattern "$APK_NAME" --pattern "$MEDIA3_SOURCE_NAME" --pattern SHA256SUMS.txt', publish)
        self.assertIn('cmp "$RUNNER_TEMP/$MEDIA3_SOURCE_NAME"', publish)

    def test_release_pipeline_orders_validation_publish_and_promotion(self) -> None:
        workflow = RELEASE.read_text(encoding="utf-8")
        names = ["candidate", "validate", "prepare-draft", "promote"]
        positions = [workflow.index(f"\n  {name}:") for name in names]
        self.assertEqual(positions, sorted(positions))
        self.assertRegex(job_block(workflow, "validate"), r"candidate_sha:")
        self.assertRegex(job_block(workflow, "prepare-draft"), r"needs:.*validate")
        self.assertIn("needs: candidate", job_block(workflow, "promote"))
        self.assertIn("if: inputs.release_action == 'publish-draft'", job_block(workflow, "promote"))
        self.assertIn("if: inputs.release_action != 'publish-draft'", job_block(workflow, "validate"))
        self.assertRegex(job_block(workflow, "candidate"), r"candidate_ref_present=")
        self.assertRegex(job_block(workflow, "prepare-draft"), r"assert_candidate_ref_state")
        self.assertRegex(job_block(workflow, "promote"), r"assert_candidate_ref_state")
        self.assertRegex(job_block(workflow, "promote"), r"promote_ref")
        self.assertNotRegex(job_block(workflow, "prepare-draft"), r"promote_ref")
        self.assertRegex(workflow, r"release-candidate/")
        self.assertRegex(workflow, r"assert_ref_state")
        publish = job_block(workflow, "prepare-draft")
        self.assertLess(
            publish.index("scripts/smoke-release-apk.sh"),
            publish.index("gh release upload"),
        )
        self.assertIn('apk="$RUNNER_TEMP/zenstream-mobile-$TAG.apk"', publish)
        self.assertIn(
            "APK_PATH: ${{ runner.temp }}/zenstream-mobile-${{ needs.candidate.outputs.tag }}.apk",
            publish,
        )

    def test_reusable_ci_checks_explicit_candidate_sha(self) -> None:
        ci = (ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8")
        self.assertRegex(ci, r"workflow_call:")
        self.assertRegex(ci, r"candidate_sha:")
        for job in ("build", "release-smoke", "instrumentation"):
            self.assertRegex(job_block(ci, job), r"ref:.*inputs\.candidate_sha")
        self.assertNotRegex(ci, r"spotlessApply")

    def test_publish_signs_the_same_candidate_artifact_smoked_by_ci(self) -> None:
        ci = (ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8")
        publish = job_block(RELEASE.read_text(encoding="utf-8"), "prepare-draft")
        self.assertIn("release_apk_artifact_id: ${{ steps.release-apk.outputs.artifact-id }}", ci)
        self.assertIn("value: ${{ jobs.build.outputs.release_apk_artifact_id }}", ci)
        self.assertIn(
            "artifact-ids: ${{ needs.build.outputs.release_apk_artifact_id }}",
            job_block(ci, "release-smoke"),
        )
        self.assertIn("artifact-ids: ${{ needs.validate.outputs.release_apk_artifact_id }}", publish)
        self.assertLess(publish.index("Download the exact APK"), publish.index('"$apksigner" sign'))
        self.assertLess(publish.index('"$apksigner" verify'), publish.index("scripts/smoke-release-apk.sh"))
        self.assertNotIn("assembleRelease", publish)

    def test_publish_smokes_signed_apk_with_kvm_enabled(self) -> None:
        workflow = RELEASE.read_text(encoding="utf-8")
        publish = job_block(workflow, "prepare-draft")
        self.assertRegex(publish, r"runs-on:\s*ubuntu-latest")
        self.assertIn("name: Enable KVM", publish)
        self.assertIn("sudo udevadm trigger --name-match=kvm", publish)
        self.assertIn("ram-size: 4096M", publish)
        self.assertIn(
            "emulator-options: -no-window -gpu swiftshader_indirect -noaudio -no-boot-anim -camera-back none",
            publish,
        )

    def test_reviewed_draft_publishes_verified_artifacts_without_rebuilding(self) -> None:
        workflow = RELEASE.read_text(encoding="utf-8")
        prepare = job_block(workflow, "prepare-draft")
        publish = job_block(workflow, "promote")
        self.assertIn("create_release_draft", prepare)
        self.assertIn("seal_release_draft", prepare)
        self.assertNotIn("publish_release_draft", prepare)
        self.assertNotIn("sync_prerelease_branch", prepare)
        prerelease = publish.split(
            "      - name: Update the prerelease branch", 1
        )[1].split("      - name:", 1)[0]
        self.assertIn("source .release-workflow/scripts/release-candidate.sh", prerelease)
        self.assertNotIn("if:", prerelease)
        self.assertLess(
            publish.index('publish_release_draft "$TAG"'),
            publish.index("sync_prerelease_branch"),
        )
        self.assertLess(
            publish.index("      - name: Promote"),
            publish.index("sync_prerelease_branch"),
        )
        self.assertLess(
            publish.index("verify_release_draft_assets"),
            publish.index('publish_release_draft "$TAG"'),
        )
        self.assertIn("if: ${{ !contains(needs.candidate.outputs.tag, '-rc.') }}", publish)
        self.assertLess(
            publish.index('publish_release_draft "$TAG"'),
            publish.index("      - name: Promote"),
        )

if __name__ == "__main__":
    unittest.main()
