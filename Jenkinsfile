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
                container('kubectl') {
                    script {
                        sh """
                            set -eu

                            echo "Deploying version: ${IMAGE_TAG}"

                            sed 's|IMAGE_PLACEHOLDER|${REGISTRY}/${IMAGE_NAME}:${IMAGE_TAG}|g' \
                                k8s/deployment.yaml | kubectl apply -f -
                        """

                        def rolloutSuccessful = true

                        try {
                            timeout(time: 180, unit: 'SECONDS') {
                                sh """
                                    kubectl rollout status \
                                        deployment/spring-demo \
                                        -n jenkins \
                                        --timeout=170s
                                """
                            }
                        } catch (Exception e) {
                            rolloutSuccessful = false

                            echo "Deployment health check failed!"
                            echo "Starting automatic rollback..."

                            sh """
                                kubectl rollout undo \
                                    deployment/spring-demo \
                                    -n jenkins
                            """

                            timeout(time: 180, unit: 'SECONDS') {
                                sh """
                                    kubectl rollout status \
                                        deployment/spring-demo \
                                        -n jenkins \
                                        --timeout=170s
                                """
                            }

                            error("Deployment failed. Previous version restored.")
                        }

                        if (rolloutSuccessful) {
                            echo "Deployment successful!"
                        }
                    }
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
