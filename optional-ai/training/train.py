"""Fit locally on closed months. Never unpickle caller input."""
import numpy as np, csv, json, pathlib, os
from history import history,sample,classic,FEATURES
from sklearn.linear_model import LogisticRegression
from lightgbm import LGBMClassifier
from catboost import CatBoostClassifier
from skl2onnx import to_onnx
from onnxmltools import convert_lightgbm
from onnxmltools.convert.common.data_types import FloatTensorType

def export(name,m,path):
    if name=='lr':
        path.write_bytes(to_onnx(m,np.zeros((1,10),'f'),options={id(m):{'zipmap':False}},target_opset=15).SerializeToString())
    elif name=='lgb':
        path.write_bytes(convert_lightgbm(m,initial_types=[('input',FloatTensorType([None,10]))],zipmap=False,target_opset=15).SerializeToString())
    else:m.save_model(str(path),format='onnx')
    import onnx
    graph=onnx.load(path)
    if name=='cat':
        assert graph.graph.node[-1].op_type=='ZipMap'
        del graph.graph.node[-1]
        graph.graph.output[1].CopyFrom(onnx.helper.make_tensor_value_info('probability_tensor',onnx.TensorProto.FLOAT,[None,2]))
    if name=='lgb': graph.graph.output[0].type.tensor_type.shape.dim[0].dim_param='N'
    onnx.checker.check_model(graph)
    onnx.save(graph,path)
def fit(x,y,root):
    root.mkdir(parents=True,exist_ok=False)
    models={'lr':LogisticRegression(max_iter=300),'lgb':LGBMClassifier(n_estimators=45,max_depth=5,random_state=17,n_jobs=2,verbosity=-1),
        'cat':CatBoostClassifier(iterations=45,depth=5,thread_count=2,allow_writing_files=False,verbose=False,random_seed=17)}
    scores={}
    for name,m in models.items():
        m.fit(x,y)
        path=root/(name+'.onnx');export(name,m,path)
        def predict(z,model=m,key=name):
            if key=='cat':return model.predict_proba(z,thread_count=2)[:,1]
            if key=='lgb':return model.booster_.predict(z,num_threads=2)
            return model.predict_proba(z)[:,1]
        scores[name]=predict
        p=predict(x[:2048])
        assert np.max(np.abs(p-m.predict_proba(x[:2048])[:,1]))<1e-4
        if name=='lgb':
            trees=m.booster_.dump_model()['tree_info']
            with (root/'boost.txt').open('w') as out:
                print('CUE2',len(trees),file=out)
                def visit(node):
                    if 'leaf_value' in node:
                        print(-1,node['leaf_value'],file=out)
                    else:
                        if node['decision_type']!='<=':raise ValueError('Only numeric splits supported')
                        print(node['split_feature'],node['threshold'],file=out)
                        visit(node['left_child']);visit(node['right_child'])
                for tree in trees:visit(tree['tree_structure'])
        if name=='cat':
            m.save_model(str(root/'cat.json'),format='json')
            write_trees(root)
        if name=='lr':
            (root/'lr.txt').write_text(' '.join(map(str,[m.intercept_[0],*m.coef_[0]])))
        print(name,'fit',len(y),flush=True)
    (root/'features.json').write_text(json.dumps(FEATURES))
    return scores

def write_trees(root):
    m=json.loads((root/'cat.json').read_text())
    scale,bias=m['scale_and_bias']
    with (root/'trees.txt').open('w') as f:
        print('CUE1',scale,bias[0],len(m['oblivious_trees']),file=f)
        for tree in m['oblivious_trees']:
            splits=tree['splits'] or []
            print(len(splits),file=f)
            for s in splits:
                assert s['split_type']=='FloatFeature'
                print(s['float_feature_index'],s['border'],file=f)
            print(*tree['leaf_values'],file=f)
    (root/'cat.json').unlink()
if __name__=='__main__':
    import sys
    h=history(1137,50000)
    fit(*sample(h,range(3,6)),pathlib.Path(sys.argv[1]))
