"""Split the pinned 4.25 network at its native scales for Adreno / Hexagon."""

import argparse
from pathlib import Path
import shutil
import tarfile
import urllib.request

import onnx
from onnx import TensorProto, helper, numpy_helper

from rife_onnx import WORK, compile_htp, export

BUNDLE = WORK / 'htp81'
QAIRT = '2a0fe5238f8d4ed46dba30668e9bdbc6e808c1d8'


def headers(repo, ref, folder, target):
    # The Qualcomm archive also contains unrelated runtimes after qnn-api/.
    url = f'https://codeload.github.com/{repo}/tar.gz/{ref}'
    with urllib.request.urlopen(url, timeout=90) as response, tarfile.open(fileobj=response, mode='r|gz') as archive:
        found = False
        for entry in archive:
            name = entry.name.partition('/')[2]
            if not name.startswith(folder + '/'):
                if found:
                    break
                continue
            if entry.isfile() and name.endswith('.h'):
                found = True
                path = target / Path(name).relative_to(folder)
                path.parent.mkdir(parents=True, exist_ok=True)
                with archive.extractfile(entry) as src, path.open('wb') as dst:
                    shutil.copyfileobj(src, dst)
    if not found:
        raise ValueError(f'Missing {folder} in {repo}')


def block(extractor, start, end, name):
    model = extractor.extract_model([start], [end])
    graph = model.graph
    graph.name = name
    # The last refinement uses only four motion channels and one mask logit.
    if name == 'block4':
        deconv = graph.node[-2]
        for weight in graph.initializer:
            if weight.name in deconv.input[1:]:
                data = numpy_helper.to_array(weight)
                data = data[:, :20] if data.ndim == 4 else data[:20]
                weight.CopyFrom(numpy_helper.from_array(data, weight.name))
        graph.output[0].type.tensor_type.shape.dim[1].dim_value = 5
        del graph.value_info[:]

    def boundary(info, key):
        n, c, h, w = (d.dim_value for d in info.type.tensor_type.shape.dim)
        info.CopyFrom(helper.make_tensor_value_info(key, TensorProto.FLOAT16, [n, h, w, c]))

    boundary(graph.input[0], 'input')
    boundary(graph.output[0], 'output')
    graph.node.insert(0, helper.make_node('Cast', ['input'], ['rgb'], name='read', to=TensorProto.FLOAT))
    graph.node.insert(1, helper.make_node('Transpose', ['rgb'], [start], name='nchw', perm=[0, 3, 1, 2]))
    graph.node.append(helper.make_node('Transpose', [end], ['nhwc'], name='nhwc', perm=[0, 2, 3, 1]))
    graph.node.append(helper.make_node('Cast', ['nhwc'], ['output'], name='write', to=TensorProto.FLOAT16))
    onnx.checker.check_model(model, full_check=True)
    return model


def compile_blocks(width, height):
    folder = WORK / 'onnx' / f'rife-4.25-blocks-{width}x{height}'
    folder.mkdir(parents=True, exist_ok=True)
    output = BUNDLE / 'models' / f'{width}x{height}'
    output.mkdir(parents=True, exist_ok=True)
    extractor = onnx.utils.Extractor(export(width, height, True, '4.25'))
    for name, start, end in [('head', '27', '45'), ('block0', '52', '112'), ('block1', '138', '198'),
                             ('block2', '225', '285'), ('block3', '312', '372'), ('block4', '396', '456')]:
        path = folder / f'{name}.onnx'
        onnx.save(block(extractor, start, end, name), path)
        binary = compile_htp(path, shared=True)
        (output / f'{name}.bin').write_bytes(binary)
        print(output.name, name, len(binary))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--size', nargs=2, type=int, help='compile only this research resolution')
    args = parser.parse_args()
    if args.size:
        compile_blocks(*((n + 63) // 64 * 64 for n in args.size))
        return
    headers('KhronosGroup/OpenCL-Headers', 'v2025.07.22', 'CL', BUNDLE / 'include/CL')
    headers('qualcomm/geniex-qairt-plugin', QAIRT, 'qnn-api/include', BUNDLE / 'include')
    compile_blocks(1280, 768)
    compile_blocks(1920, 1088)


if __name__ == '__main__':
    main()
