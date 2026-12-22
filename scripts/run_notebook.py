"""Execute the synthetic tutorial without storing outputs in the source tree."""
from pathlib import Path

import nbformat
from nbclient import NotebookClient

root = Path(__file__).resolve().parents[1]
path = root / "examples/python/cacheoncue.ipynb"
book = nbformat.read(path, as_version=4)
nbformat.validate(book)
NotebookClient(book, kernel_name="python3", timeout=45).execute(cwd=str(path.parent))
print("PASS Jupyter tutorial", sum(c.cell_type == "code" for c in book.cells), "code cells")
