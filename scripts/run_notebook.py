"""Run the wheel tutorial. The default always requires a separate Jupyter kernel."""

import argparse
import asyncio
import os
from pathlib import Path

import nbformat
from nbclient import NotebookClient


async def local_cells(book, directory):
    """Explicit diagnostic when the host does not permit kernel sockets."""
    from ipykernel.inprocess.manager import InProcessKernelManager

    before = Path.cwd()
    manager = InProcessKernelManager()
    manager.start_kernel()
    try:
        os.chdir(directory)
        shell = manager.kernel.shell
        for cell in book.cells:
            if cell.cell_type == "code":
                result = await shell.run_cell_async(
                    cell.source, transformed_cell=shell.transform_cell(cell.source)
                )
                result.raise_error()
    finally:
        os.chdir(before)
        manager.shutdown_kernel()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--in-process", action="store_true", help="Diagnostic only, no TCP coverage"
    )
    args = parser.parse_args()
    path = Path(__file__).resolve().parents[1] / "examples/python/cacheoncue.ipynb"
    book = nbformat.read(path, as_version=4)
    nbformat.validate(book)
    count = sum(c.cell_type == "code" for c in book.cells)
    if not count:
        raise ValueError("No code cells")
    if args.in_process:
        asyncio.run(local_cells(book, path.parent))
        print(
            "PASS in-process diagnostic",
            count,
            "code cells. Separate kernel unverified.",
        )
    else:
        NotebookClient(book, kernel_name="python3", timeout=45).execute(
            cwd=str(path.parent)
        )
        print("PASS Jupyter tutorial", count, "code cells")


if __name__ == "__main__":
    main()
