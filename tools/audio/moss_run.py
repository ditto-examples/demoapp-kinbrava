"""Run a batch of MOSS-SoundEffect v2 jobs inside the MOSS venv (called by engines._moss; not run by hand).

argv[1] is a JSON file: {"model_dir", "device", "torch_dtype", "jobs": [{"prompt", "seconds", "seed", "steps", "out"}]}.
Same calls as MOSS's infer_from_pipeline.py, but the pipeline loads once and each WAV is written with soundfile.
The working directory is moss_soundeffect_v2/ (its parent holds the package).
"""
import json
import os
import sys
from pathlib import Path

import soundfile as sf
import torch

sys.path.insert(0, str(Path.cwd().parent))
from moss_soundeffect_v2 import MossSoundEffectPipeline  # noqa: E402


def main(path: str) -> None:
    cfg = json.loads(Path(path).read_text())
    pipe = MossSoundEffectPipeline.from_pretrained(cfg["model_dir"], torch_dtype=getattr(torch, cfg["torch_dtype"]),
                                                   device=cfg["device"])
    for j in cfg["jobs"]:
        audio = pipe(prompt=j["prompt"], seconds=j["seconds"], num_inference_steps=j["steps"], cfg_scale=4.0,
                     sigma_shift=5.0, seed=j["seed"])
        os.makedirs(os.path.dirname(j["out"]), exist_ok=True)
        sf.write(j["out"], audio[0].detach().float().cpu().numpy().T, pipe.sample_rate)
        print(f"made {j['out']}", flush=True)


if __name__ == "__main__":
    main(sys.argv[1])
