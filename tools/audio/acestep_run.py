"""Runs inside ACE-Step 1.5's own environment (engines.py starts it): render a list of instrumental jobs.

  <ACE-Step>/.venv/bin/python tools/audio/acestep_run.py jobs.json     (cwd = the ACE-Step checkout)

jobs.json: [{"caption", "seconds", "seed", "bpm" (or null), "out"}]. Each finished take is moved to its `out` at
once, so a crash keeps the takes already made. Models load once (DiT turbo + the 5 Hz LM on MLX, as the macOS
scripts do); the LM is $RR_ACESTEP_LM (default acestep-5Hz-lm-1.7B).
"""
import json
import os
import shutil
import sys
import tempfile

sys.path.insert(0, os.getcwd())
os.environ.setdefault("ACESTEP_LM_BACKEND", "mlx")

from acestep.handler import AceStepHandler  # noqa: E402
from acestep.inference import GenerationConfig, GenerationParams, generate_music  # noqa: E402
from acestep.llm_inference import LLMHandler  # noqa: E402


def main(jobs_path):
    jobs = json.load(open(jobs_path))
    root = os.getcwd()
    dit = AceStepHandler()
    msg, ok = dit.initialize_service(project_root=root, config_path="acestep-v15-turbo", device="auto")
    if not ok:
        sys.exit(f"ACE-Step DiT init failed: {msg}")
    llm = LLMHandler()
    msg, ok = llm.initialize(checkpoint_dir=os.path.join(root, "checkpoints"),
                             lm_model_path=os.environ.get("RR_ACESTEP_LM", "acestep-5Hz-lm-1.7B"),
                             backend="mlx", device="auto")
    if not ok:
        sys.exit(f"ACE-Step LM init failed: {msg}")
    for j in jobs:
        params = GenerationParams(caption=j["caption"], lyrics="[Instrumental]", instrumental=True,
                                  duration=float(j["seconds"]), bpm=j.get("bpm"), seed=int(j["seed"]))
        config = GenerationConfig(batch_size=1, use_random_seed=False, seeds=[int(j["seed"])], audio_format="wav")
        with tempfile.TemporaryDirectory() as tmp:
            result = generate_music(dit, llm, params, config, save_dir=tmp)
            if not result.success:
                sys.exit(f"ACE-Step failed on {j['out']}: {result.error}")
            os.makedirs(os.path.dirname(j["out"]), exist_ok=True)
            shutil.move(result.audios[0]["path"], j["out"])
        print(f"made {j['out']}", flush=True)


if __name__ == "__main__":
    main(sys.argv[1])
