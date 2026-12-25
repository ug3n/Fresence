"""A pytest run of the harness tests gets its own temp dir and removes it: the tests leave fixtures behind and /tmp is RAM here."""
import os
import shutil
import tempfile

SCRATCH = tempfile.mkdtemp(prefix="fresence-scratch-test.")
# Scripts under test take TMPDIR, and tools/test/verify among them sweeps FRESENCE_SCRATCH_ROOT: a test never sweeps the machine's /tmp.
os.environ["TMPDIR"] = os.environ["FRESENCE_SCRATCH_ROOT"] = tempfile.tempdir = SCRATCH


def pytest_unconfigure():
    shutil.rmtree(SCRATCH, ignore_errors=True)
