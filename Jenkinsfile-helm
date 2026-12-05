pipeline {
    agent {
        kubernetes {
            cloud 'kubernetes'
            defaultContainer 'jnlp'

            yaml '''
apiVersion: v1
kind: Pod
spec:
  serviceAccountName: jenkins
  containers:
    - name: git
      image: alpine/git:2.47.2
      command:
        - cat
      tty: true

    - name: kaniko
      image: gcr.io/kaniko-project/executor:v1.24.0-debug
      command:
        - /busybox/cat
      tty: true

    - name: kubectl
      image: alpine:3.20
      command:
        - /bin/sh
        - -c
      args:
        - |
          set -e
          apk add --no-cache curl ca-certificates
          case "$(uname -m)" in
            x86_64) ARCH=amd64 ;;
            aarch64|arm64) ARCH=arm64 ;;
            *) echo "Unsupported architecture"; exit 1 ;;
          esac
          curl -fsSLo /usr/local/bin/kubectl \
            "https://dl.k8s.io/release/v1.31.4/bin/linux/${ARCH}/kubectl"
          chmod +x /usr/local/bin/kubectl
          kubectl version --client
          sleep infinity
      tty: true

    - name: helm
      image: alpine/helm:3.17.3
      command:
        - cat
      tty: true
'''
        }
    }

    options {
        skipDefaultCheckout(true)
        timestamps()
        disableConcurrentBuilds()
        timeout(time: 20, unit: 'MINUTES')
    }

    environment {
        REGISTRY = 'registry.minikube:80'
        IMAGE_NAME = 'spring-demo'
        IMAGE_TAG = "${BUILD_NUMBER}"
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm

                script {
                    env.GIT_COMMIT_SHORT = sh(
                        script: 'git rev-parse --short=12 HEAD',
                        returnStdout: true
                    ).trim()

                    env.IMAGE_TAG = env.GIT_COMMIT_SHORT

                    echo "Git commit: ${env.GIT_COMMIT_SHORT}"
                    echo "Image tag: ${env.IMAGE_TAG}"
                }
            }
        }

        stage('Build and Test') {
            steps {
                withMaven(
                    maven: 'Maven-3.9.9',
                    mavenLocalRepo: '.repository'
                ) {
                    sh '''
                        java -version
                        mvn -version
                        mvn -B clean verify
                    '''
                }
            }
        }

        stage('Build Image') {
            steps {
                container('kaniko') {
                    sh '''
                        /kaniko/executor \
                          --context="${WORKSPACE}" \
                          --dockerfile="${WORKSPACE}/Dockerfile" \
                          --destination="${REGISTRY}/${IMAGE_NAME}:${IMAGE_TAG}" \
                          --insecure \
                          --skip-tls-verify
                    '''
                }
            }
        }

        stage('Deploy') {
            steps {
                script {
                    def releaseName = 'spring-demo'
                    def namespace = 'jenkins'
                    def chartPath = './k8s/helm'
                    def valuesFile = './k8s/helm/services/spring-demo/values.yaml'

                    echo "Deploying version: ${IMAGE_TAG}"
                    echo "Image: ${REGISTRY}/${IMAGE_NAME}:${IMAGE_TAG}"

                    // Verify Helm is available.
                    container('helm') {
                        sh '''
                            helm version
                            helm lint ./k8s/helm \
                                -f ./k8s/helm/services/spring-demo/values.yaml
                        '''

                        // Deploy and automatically roll back on failure.
                        sh """
                            set -eu

                            helm upgrade --install ${releaseName} ${chartPath} \
                                -f ${valuesFile} \
                                --set-string image.repository=${REGISTRY}/${IMAGE_NAME} \
                                --set-string image.tag=${IMAGE_TAG} \
                                -n ${namespace} \
                                --create-namespace \
                                --atomic \
                                --timeout 170s \
                                --history-max 10
                        """
                    }

                    // Verify Kubernetes rollout.
                    container('kubectl') {
                        timeout(time: 180, unit: 'SECONDS') {
                            sh """
                                kubectl rollout status \
                                    deployment/${releaseName} \
                                    -n ${namespace} \
                                    --timeout=170s
                            """
                        }
                    }

                    echo "Deployment successful!"
                }
            }
        }
    }

    post {
        failure {
            container('kubectl') {
                sh '''
                    echo "===== Deployment ====="
                    kubectl describe deployment spring-demo -n jenkins || true

                    echo "===== Pods ====="
                    kubectl get pods -n jenkins -o wide || true

                    echo "===== Pod descriptions ====="
                    kubectl describe pods -n jenkins -l app=spring-demo || true

                    echo "===== Application logs ====="
                    kubectl logs -n jenkins -l app=spring-demo \
                        --all-containers=true --tail=200 || true

                    echo "===== Events ====="
                    kubectl get events -n jenkins \
                        --sort-by=.lastTimestamp || true
                '''
            }
        }
    }
}